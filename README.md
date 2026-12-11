# Cross-Border Payment Simulator

A production-grade simulation of an international payment network built with Spring Boot.
It models how real banks move money across borders — covering SWIFT message routing,
ISO 20022 messaging, FX conversion chains, nostro/vostro account management,
AML compliance, settlement delays, triangular arbitrage detection, and a live dashboard.

---

## Table of Contents

1. [What This Simulates](#what-this-simulates)
2. [Core Concepts Explained](#core-concepts-explained)
3. [Architecture](#architecture)
4. [Project Structure](#project-structure)
5. [Tech Stack](#tech-stack)
6. [Getting Started](#getting-started)
7. [The Dashboard](#the-dashboard)
8. [REST API Reference](#rest-api-reference)
9. [ISO 20022 Messages](#iso-20022-messages)
10. [Payment Flow — Step by Step](#payment-flow--step-by-step)
11. [Seeded Data](#seeded-data)
12. [Configuration](#configuration)
13. [Known Limitations](#known-limitations)

---

## What This Simulates

When you send money from Nigeria to the UK in real life, it does not travel directly.
It passes through a chain of correspondent banks, gets converted through FX markets,
is checked against sanctions lists, and settles on a T+1 or T+2 basis.
This project simulates all of that:

```
NGN Wallet (GTBank Nigeria)
    │
    │  pacs.008 (ISO 20022 credit transfer)
    ▼
Citibank USD Hub (CITIUS33)   ← correspondent bank
    │
    │  pacs.008
    ▼
Barclays UK (BARCGB22)
    │
    │  pacs.002 ACK at each hop
    ▼
GBP Beneficiary Account
```

Every step generates real ISO 20022 XML, debits the correct nostro account,
checks liquidity, applies fees, and asynchronously settles after a delay.

---

## Core Concepts Explained

### SWIFT Network
SWIFT (Society for Worldwide Interbank Financial Telecommunication) is the messaging
network banks use to instruct each other to move money. Banks are identified by a
BIC (Bank Identifier Code), e.g. `BARCGB22` = Barclays, Great Britain.

This simulator models 10 banks across 4 countries connected in a correspondent topology.

### ISO 20022
The global standard for financial messaging XML. Three message types are implemented:

| Message | Full Name | When Used |
|---|---|---|
| `pacs.008.001.08` | FI-to-FI Customer Credit Transfer | Instructing a payment hop |
| `pacs.002.001.10` | Payment Status Report | ACK/NACK response per hop |
| `camt.056.001.08` | Payment Cancellation Request | Recalling a payment |

Each message contains mandatory fields: `MsgId`, `CreDtTm`, `NbOfTxs`, `SttlmInf`,
`EndToEndId`, `TxId`, `IntrBkSttlmAmt`, `IntrBkSttlmDt`, `ChrgBr`, agent BICs,
debtor/creditor names and account IDs.

### Nostro / Vostro Accounts
These are how banks hold money at each other to facilitate cross-border payments.

- **Nostro** = "our money, held at your bank" (from the sending bank's perspective)
- **Vostro** = "your money, held at our bank" (from the receiving bank's perspective)

Example: GTBank holds a USD nostro account at Citibank. When GTBank sends a USD
payment, Citibank debits that nostro account. This simulator tracks those balances
and debits them on every payment hop.

### FX Engine
Payments are priced through a two-leg chain at the **mid-market** rate:
```
Source Currency → USD (intermediate) → Target Currency
```
The customer rate is the mid rate minus a 0.5% spread. A quote (`POST /api/fx/quote`) locks
that rate for 30 seconds and can be used once, so the rate the customer sees is the rate they get.
Mid rates drift ±1% every 5 seconds with mean reversion towards their starting values.
Amounts are rounded to each currency's minor units with banker's rounding (HALF_EVEN).

### Fees and charge bearer
The sender bank fee is 1.5% + USD 2 (converted into the source currency). Who pays
the correspondents depends on the charge bearer, as in real SWIFT payments:

| Option | ISO `ChrgBr` | Customer pays | Intermediaries |
|---|---|---|---|
| `OUR` | `DEBT` | amount + fee + USD 15 surcharge | take nothing, beneficiary gets the full converted amount |
| `SHA` (default) | `SHAR` | amount + fee | each deducts USD 10 (in the target currency) |
| `BEN` | `CRED` | amount only; fee comes out of it | each deducts USD 10 |

### Compliance Engine (AML Simulation)
Every payment is screened before any money moves:
- **Sanctions, exact match** on sender or receiver (names normalised, company suffixes dropped) → `REJECTED` (RR04)
- **Sanctions, fuzzy match** (similarity ≥ 0.85, e.g. a misspelling) → `ON_HOLD`
- **AML threshold**: USD equivalent over 10,000 → `ON_HOLD` (amounts are compared in USD, not raw NGN)
- **Velocity**: 5+ payments from one sender within 10 minutes → `ON_HOLD`

Held payments wait for a compliance officer: `POST /api/compliance/{id}/release` or `/reject`.

### Settlement Engine
Accepted payments are `PENDING`. A scheduler hands each one to the beneficiary bank after
5 seconds. The beneficiary bank either credits the customer (pacs.002 `ACCC` → `SETTLED`) or,
5% of the time, rejects it (pacs.002 `RJCT AC04`, closed account) and everything is unwound.
Payments accepted after the 15:00 cut-off, or at a weekend, get the next business day as value date.

### Ledger
Every money movement is posted as a balanced double-entry journal: customer debit, fee income,
each bank's FX position, nostro/vostro legs per hop, suspense while funds are in flight, and the
final beneficiary credit. Rejections and recalls post mirror-image reversal journals, so a failed
payment nets to zero on every account.

### Treasury
When a nostro falls below 25% of its target balance, treasury funds it back up to target from
the liquidity pool of that currency, and the movement is posted to the ledger.

### Arbitrage Engine
Triangular arbitrage is when you exploit rate inconsistencies across three currencies
to make a risk-free profit. For example:
```
Start with $1 → convert to EUR → convert to GBP → convert back to USD
If you end up with more than $1, that gap is an arbitrage opportunity.
```
The engine scans three triangles every 5 seconds and records any opportunity
where the profit exceeds 0.1%.

---

## Architecture

```
┌──────────────────────────────────────────────────────────────┐
│                       REST API Layer                         │
│        CrossBorderController  +  ApiExceptionHandler         │
└──────────────────────────────┬───────────────────────────────┘
                               │
┌──────────────────────────────▼───────────────────────────────┐
│                CrossBorderService (orchestrator)             │
│  idempotency → route → quote/fees → compliance → execute     │
└──┬─────────────┬──────────────┬──────────────┬───────────────┘
   ▼             ▼              ▼              ▼
RoutingService  QuoteService   ComplianceService  FeeService
(BFS over       (FxService)    (sanctions, AML,
 nostro graph)                  velocity)
                               │
                 execute, hop by hop (one DB transaction):
                 NostroVostroService  lock + debit nostro
                 LedgerService        balanced journals
                 IsoMessageBuilder    pacs.008 / pacs.002
                 SwiftNetworkService  message store
                 ReversalService      unwind on AM04
                               │
SimulationJobs (scheduler):
  every 1s   SettlementService  → pacs.002 ACCC → SETTLED  (or RJCT AC04 → unwind)
  every 10s  LiquidityService   → treasury nostro top-ups
  every 5s   FxService          → rate drift
ArbitrageEngine    → scans every 5s
RateStreamService  → /topic/rates every 2s
PaymentEventPublisher → /topic/payments (and Kafka when enabled), after commit
```

---

## Project Structure

```
src/main/java/com/baghadom/cross_border_payment_simulator/
│
├── config/
│   ├── WebSocketConfig.java        STOMP WebSocket broker setup
│   ├── SchedulingConfig.java       Enables background jobs (sim.scheduling.enabled)
│   └── KafkaConfig.java            Payment-events topic when sim.kafka.enabled=true
│
├── controller/
│   └── CrossBorderController.java  All REST endpoints
│
├── dto/                            CrossBorderRequest/Response, QuoteRequest, RecallRequest
│
├── entity/
│   ├── CrossBorderTxn.java         Payment: amounts, route, status, UETR, value date
│   ├── FxQuote.java                Firm, single-use FX quote
│   ├── LedgerEntry.java            Double-entry ledger line
│   ├── FxRate.java                 Currency pair rate (e.g. NGN_USD)
│   ├── LiquidityPool.java          Treasury reserve per currency
│   ├── Bank.java                   Bank node with BIC, country, home currency
│   ├── NostroVostroAccount.java    Correspondent account (also a routing edge)
│   ├── SwiftMessage.java           ISO 20022 message per hop, in order
│   └── ArbitrageOpportunity.java   Detected triangular arbitrage window
│
├── exception/                      PaymentException + ApiExceptionHandler (JSON errors)
├── repository/                     Spring Data JPA repositories, with FOR UPDATE locks
├── util/                           ChargeBearer (OUR/SHA/BEN ↔ DEBT/SHAR/CRED), Iban (mod-97)
│
├── service/
│   ├── CrossBorderService.java     Orchestrator: send, execute, holds, recall
│   ├── RoutingService.java         Shortest correspondent chain from the nostro graph
│   ├── QuoteService.java           Firm quotes: spread, fee, converted amount
│   ├── FxService.java              Mid rates, USD-pivot cross rates, rounding, drift
│   ├── FeeService.java             Sender fee and intermediary charges by charge bearer
│   ├── ComplianceService.java      Sanctions (exact + fuzzy), AML in USD, velocity
│   ├── NostroVostroService.java    Locked debits/credits of correspondent accounts
│   ├── LedgerService.java          Balanced journals, reversals, trial balance
│   ├── IsoMessageBuilder.java      pacs.008, pacs.002, camt.056, camt.029 XML
│   ├── SwiftNetworkService.java    Message store per transaction
│   ├── SettlementService.java      Beneficiary bank answer, value dates
│   ├── ReversalService.java        Unwinds nostro debits and ledger
│   ├── LiquidityService.java       Treasury top-ups from liquidity pools
│   ├── PaymentEventPublisher.java  WebSocket / Kafka status events
│   ├── SimulationJobs.java         Scheduler for settlement, treasury, rates
│   ├── ArbitrageEngine.java        Triangular arbitrage scanner
│   └── RateStreamService.java      WebSocket rate broadcaster (every 2s)
│
└── CrossBorderPaymentSimulatorApplication.java
```

---

## Tech Stack

| Component | Technology |
|---|---|
| Framework | Spring Boot 3.4.4 |
| Language | Java 17 |
| Database | H2 (in-memory) |
| ORM | Spring Data JPA + Hibernate 6 |
| Validation | Jakarta Bean Validation |
| Events | WebSocket; Kafka optional (spring-kafka) |
| Real-time | Spring WebSocket (STOMP over SockJS) |
| Messaging standard | ISO 20022 (hand-crafted XML) |
| Build tool | Maven |
| Utilities | Lombok |
| Frontend | Vanilla HTML/JS + Chart.js + SockJS + STOMP.js |

---

## Getting Started

### Prerequisites

- Java 17 or higher
- Maven (or use the included `mvnw` wrapper)
- No database setup needed — H2 runs in memory
- No Kafka broker needed — WebSocket handles real-time streaming

### Run

```bash
# Clone and enter the project
cd cross-border-payment-simulator

# Run with Maven wrapper
./mvnw spring-boot:run          # Linux / macOS
mvnw.cmd spring-boot:run        # Windows
```

Or run `CrossBorderPaymentSimulatorApplication.java` directly from IntelliJ.

### Run the tests

```bash
./mvnw test
```

`PaymentFlowTests` runs the full flows against the seeded network with background jobs off:
routing, FX and fee arithmetic, ISO XML, ledger balance, AML holds, sanctions, AM04 unwinding,
settlement, recall, quotes, idempotency and validation errors.

The app starts on **http://localhost:8080**

### Verify it started

You should see in the logs:
```
Tomcat started on port 8080
SimpleBrokerMessageHandler: Started
H2 console available at '/h2-console'
```

---

## The Dashboard

Open **http://localhost:8080** in your browser.

```
┌─────────────────────────────────────────────────────────────┐
│  🌍 Cross-Border Payment Simulator    [SWIFT + ISO 20022]   │
│                                              ● Live         │
├──────────────────────────────────────────────────────────────┤
│  📡 Live FX Rates (WebSocket — updates every 2s)            │
│  NGN/USD ▲  USD/GBP ▼  USD/EUR ▲  EUR/GBP ...              │
├─────────────────────────┬────────────────────────────────────┤
│  📈 Rate Chart          │  💸 Send Payment                  │
│  (switchable pair)      │  Sender / Receiver / BICs         │
│                         │  Amount / Source / Target CCY     │
│                         │  [Send Payment →]                 │
├─────────────────────────┴────────────────────────────────────┤
│  [Transactions] [SWIFT Route] [Ledger] [Nostro] [Arbitrage] │
│                                                              │
│  Transactions tab: live table + Recall / Release / Reject   │
│  SWIFT Route tab:  hop chain; click a message for its XML   │
│  Ledger tab:       double-entry postings of the txn         │
│  Nostro/Vostro tab: account balances (red = low balance)    │
│  Arbitrage tab:    detected opportunities with profit %     │
└──────────────────────────────────────────────────────────────┘
```

### Sending a payment from the dashboard

1. Fill in Sender Name (e.g. `Alice`) and Receiver Name (e.g. `Bob`)
2. Select Sender BIC — the originating bank (e.g. `GTBINGLA` for GTBank Nigeria)
3. Select Receiver BIC — the destination bank (e.g. `BARCGB22` for Barclays UK)
4. Enter Amount (e.g. `5000`)
5. Set Source Currency to `NGN`, Target Currency to `GBP`, and who pays the charges
6. Click **Send Payment →** (each click sends a fresh `Idempotency-Key`)
7. The response box shows debit, fee, rate, converted and credited amounts, route and value date
8. Switch to the **SWIFT Route** tab, select the transaction, see every hop, click a message for its XML
9. The status moves from `PENDING` to `SETTLED` (or `REJECTED AC04`) by itself after ~5 seconds;
   payments over USD 10,000 show `ON_HOLD` with Release / Reject buttons

---

## REST API Reference

Base URL: `http://localhost:8080/api`. Errors are JSON: `{"code": "...", "message": "..."}`.

### Send a cross-border payment

```
POST /api/cross-border/send
Content-Type: application/json
Idempotency-Key: 6f1c...            (optional; a retry with the same key returns the original payment)
```

Request body:
```json
{
  "sender": "Alice",
  "receiver": "Bob",
  "senderBic": "GTBINGLA",
  "receiverBic": "DEUTDEDB",
  "amount": 500000,
  "sourceCurrency": "NGN",
  "targetCurrency": "EUR",
  "chargeBearer": "SHA",
  "quoteId": null,
  "creditorAccount": "DE89370400440532013000",
  "purposeCode": "SUPP",
  "remittanceInfo": "Invoice 1042"
}
```
Only the first seven fields are required. BICs must be 8 or 11 characters; an account that looks
like an IBAN must pass the mod-97 check.

Response (`200` in flight, `202` on hold, `422` rejected):
```json
{
  "txnId": "3f2a1b4c-...",
  "uetr": "3f2a1b4c-...",
  "status": "PENDING",
  "chargeBearer": "SHA",
  "debitAmount": 510576.00,
  "fee": 10576.00,
  "fxRate": 0.0005950100,
  "convertedAmount": 297.50,
  "intermediaryCharges": 9.20,
  "creditedAmount": 288.30,
  "valueDate": "2026-12-11",
  "route": ["GTBINGLA>CITIUS33:USD", "CITIUS33>DEUTDEDB:EUR"],
  "replayed": false,
  "isoMessage": "<?xml version=\"1.0\"...pacs.008...",
  "swiftHops": [
    { "seq": 1, "messageType": "pacs.008", "senderBic": "GTBINGLA", "receiverBic": "CITIUS33", "currency": "USD", "status": "SENT" },
    { "seq": 2, "messageType": "pacs.002", "senderBic": "CITIUS33", "receiverBic": "GTBINGLA", "status": "ACSP" },
    { "seq": 3, "messageType": "pacs.008", "senderBic": "CITIUS33", "receiverBic": "DEUTDEDB", "currency": "EUR", "status": "SENT" },
    { "seq": 4, "messageType": "pacs.002", "senderBic": "DEUTDEDB", "receiverBic": "CITIUS33", "status": "ACSP" }
  ]
}
```

About 5 seconds later the beneficiary bank answers with pacs.002 `ACCC` and the status becomes `SETTLED`.

### Other endpoints

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/api/fx/quote` | Firm quote `{amount, sourceCurrency, targetCurrency, chargeBearer}`, valid 30s, single use |
| `GET` | `/api/cross-border/{txnId}` | One payment with its messages |
| `POST` | `/api/cross-border/{txnId}/recall` | camt.056 recall `{reason: DUPL\|CUST\|FRAD\|TECH\|UPAY}` |
| `GET` | `/api/routes?from=GTBINGLA&to=DEUTDEDB&currency=EUR` | Preview the correspondent route |
| `GET` | `/api/compliance/holds` | Payments waiting for review |
| `POST` | `/api/compliance/{txnId}/release` | Release a hold (payment executes) |
| `POST` | `/api/compliance/{txnId}/reject` | Reject a hold |
| `GET` | `/api/ledger/{txnId}` | Ledger entries of a payment |
| `GET` | `/api/ledger/trial-balance` | Debits, credits and net per account and currency |
| `GET` | `/api/liquidity` | Treasury liquidity pools |
| `GET` | `/api/transactions` | All payment transactions |
| `GET` | `/api/rates` | All current FX rates |
| `GET` | `/api/banks` | All banks in the network |
| `GET` | `/api/nostro` | All nostro/vostro accounts |
| `GET` | `/api/nostro/{bic}` | Accounts owned by a bank |
| `GET` | `/api/arbitrage` | Last 20 arbitrage opportunities |
| `GET` | `/api/swift/{txnId}` | All SWIFT messages for a transaction, in order |

WebSocket (STOMP over SockJS at `/ws`): `/topic/rates` and `/topic/payments`.

### Test cases to try

| Request | Result |
|---|---|
| `"sender": "sanctioned_user"` | `422`, `REJECTED`, RR04 sanctions match |
| `"receiver": "Darkwater Tradin"` | `202`, `ON_HOLD`, possible sanctions match |
| `"amount": 15000, "sourceCurrency": "USD"` | `202`, `ON_HOLD`, AML threshold |
| `"amount": 50000, "sourceCurrency": "NGN"` | `200`, `PENDING` (about USD 32) |
| USD 5,000,000 from `CITIUS33` to `BARCGB22` in GBP, then release | `REJECTED`, AM04: nostro too small, everything refunded |
| `"targetCurrency": "USD"` to `BARCGB22` | `422`, `NO_ROUTE` (Barclays is reachable only in GBP) |
| `"senderBic": "CITIVUS33"` | `400`, `VALIDATION_FAILED` (9-character BIC) |
| Recall a `PENDING` payment | camt.056 → camt.029 `CNCL`, `CANCELLED`, funds returned |
| Recall a `SETTLED` payment | camt.029 `RJCR` (CUST), payment stands |

---

## ISO 20022 Messages

| Message | When |
|---|---|
| `pacs.008.001.08` | One per hop, with that hop's amount and currency. The first hop's is stored on the transaction. |
| `pacs.002.001.10` | Status from the receiving bank of each hop (`ACSP`), from the beneficiary bank (`ACCC` / `RJCT AC04`), or a liquidity rejection (`RJCT AM04`) |
| `camt.056.001.08` | Recall (cancellation request) |
| `camt.029.001.09` | Answer to the recall (`CNCL` or `RJCR`) |

Identifiers respect the 35-character limit, every message carries the UETR (gpi tracking id),
text is XML-escaped and IBANs go in `<IBAN>`.

### pacs.008 example (abbreviated, first hop)

```xml
<Document xmlns="urn:iso:std:iso:20022:tech:xsd:pacs.008.001.08">
  <FIToFICstmrCdtTrf>
    <GrpHdr>
      <MsgId>MSG4F1A...</MsgId>
      <CreDtTm>2026-12-11T14:00:00+01:00</CreDtTm>
      <NbOfTxs>1</NbOfTxs>
      <SttlmInf><SttlmMtd>INDA</SttlmMtd></SttlmInf>
    </GrpHdr>
    <CdtTrfTxInf>
      <PmtId>
        <InstrId>TX19C2E...</InstrId>
        <EndToEndId>E2E7B30...</EndToEndId>
        <TxId>TX19C2E...</TxId>
        <UETR>3f2a1b4c-...</UETR>
      </PmtId>
      <IntrBkSttlmAmt Ccy="USD">323.38</IntrBkSttlmAmt>
      <IntrBkSttlmDt>2026-12-11</IntrBkSttlmDt>
      <InstdAmt Ccy="NGN">500000</InstdAmt>
      <XchgRate>0.00065</XchgRate>
      <ChrgBr>SHAR</ChrgBr>
      <InstgAgt><FinInstnId><BICFI>GTBINGLA</BICFI></FinInstnId></InstgAgt>
      <InstdAgt><FinInstnId><BICFI>CITIUS33</BICFI></FinInstnId></InstdAgt>
      <IntrmyAgt1><FinInstnId><BICFI>CITIUS33</BICFI></FinInstnId></IntrmyAgt1>
      <Dbtr><Nm>Alice</Nm><PstlAdr><Ctry>NG</Ctry></PstlAdr></Dbtr>
      <DbtrAcct><Id><Othr><Id>ACC-ALICE</Id></Othr></Id></DbtrAcct>
      <DbtrAgt><FinInstnId><BICFI>GTBINGLA</BICFI></FinInstnId></DbtrAgt>
      <CdtrAgt><FinInstnId><BICFI>DEUTDEDB</BICFI></FinInstnId></CdtrAgt>
      <Cdtr><Nm>Bob</Nm><PstlAdr><Ctry>DE</Ctry></PstlAdr></Cdtr>
      <CdtrAcct><Id><IBAN>DE89370400440532013000</IBAN></Id></CdtrAcct>
      <Purp><Cd>SUPP</Cd></Purp>
      <RmtInf><Ustrd>Invoice 1042</Ustrd></RmtInf>
    </CdtTrfTxInf>
  </FIToFICstmrCdtTrf>
</Document>
```

### Status and reason codes used

| Code | Meaning |
|---|---|
| `ACSP` | Accepted, settlement in process |
| `ACCC` | Accepted, credited to the creditor's account |
| `RJCT` | Rejected |
| `AM04` | Insufficient funds (nostro could not cover the hop) |
| `AC04` | Closed account (beneficiary bank rejection) |
| `RR04` | Regulatory reason (sanctions) |
| `CNCL` / `RJCR` | Recall accepted / rejected |

---

## Payment Flow — Step by Step

Here is what happens when you POST to `/api/cross-border/send`. Steps 1–7 run in one database
transaction; a business rejection is recorded and returned, not rolled back.

```
1. IDEMPOTENCY
   └─ Same Idempotency-Key as an earlier request? → return that payment (replayed: true)

2. ROUTE
   └─ Breadth-first search over the nostro accounts (owner can pay correspondent in currency)
   └─ Last leg must settle in the target currency, e.g. GTBINGLA → CITIUS33 (USD) → DEUTDEDB (EUR)
   └─ No route → 422 NO_ROUTE

3. QUOTE AND FEES
   └─ Use the firm quote (quoteId) or price now: mid rate via USD, minus 0.5% spread
   └─ Sender fee = 1.5% + USD 2; charge bearer decides who pays what

4. INTERMEDIARY CHARGES
   └─ SHA/BEN: USD 10 per intermediary, deducted from the amount in flight

5. COMPLIANCE
   └─ Exact sanctions match → REJECTED      Fuzzy match / AML / velocity → ON_HOLD

6. EXECUTE (hop by hop, all route accounts locked FOR UPDATE in a fixed order)
   └─ Ledger: debit customer, credit fee income and FX position
   └─ For each hop:
       a. pacs.008 with this hop's amount and currency
       b. Debit the nostro; if it can't cover it → pacs.002 RJCT AM04, unwind, REJECTED
       c. Ledger: nostro/vostro legs, funds to the next bank's suspense
       d. pacs.002 ACSP from the next bank
       e. Intermediary takes its charge, passes the rest on

7. RESPOND  → status PENDING, settle after 5s

8. SETTLEMENT (scheduler)
   └─ Beneficiary bank: pacs.002 ACCC, credit customer → SETTLED
   └─ or pacs.002 RJCT AC04 → unwind nostros and ledger → REJECTED
```

---

## Seeded Data

The following data is loaded automatically on every startup from `data.sql`:

### Banks

| BIC | Name | Country | Currency |
|---|---|---|---|
| `GTBINGLA` | Guaranty Trust Bank | Nigeria | NGN |
| `ZENITHNG` | Zenith Bank | Nigeria | NGN |
| `FCMBNGLA` | First City Monument Bank | Nigeria | NGN |
| `ABNGNGLA` | Access Bank | Nigeria | NGN |
| `CITIUS33` | Citibank N.A. (USD Hub) | United States | USD |
| `CHASUS33` | JPMorgan Chase | United States | USD |
| `BARCGB22` | Barclays Bank UK | United Kingdom | GBP |
| `HSBCGB2L` | HSBC UK | United Kingdom | GBP |
| `DEUTDEDB` | Deutsche Bank | Germany | EUR |
| `BNPAFRPP` | BNP Paribas | France | EUR |

The Citibank BIC was `CITIVUS33` (9 characters, not a valid BIC); it is now `CITIUS33`.

### FX Rates (starting values, drift every 5s)

| Pair | Rate |
|---|---|
| NGN_USD | 0.00065 |
| USD_NGN | 1538.0 |
| USD_GBP | 0.79 |
| USD_EUR | 0.92 |
| EUR_GBP | 0.86 |
| GBP_USD | 1.265 |
| EUR_USD | 1.087 |

### Correspondent accounts (routing edges)

Twenty-six accounts connect every bank: Nigerian banks reach the US hubs in USD (GTBank also has a
direct GBP line to Barclays), the US hubs hold GBP/EUR lines in Europe, USD lines with each other
and NGN lines in Nigeria, and the European banks hold USD lines back to the hubs. See `data.sql`
or `GET /api/nostro` for the full list. Each account's starting balance is also its treasury target.

---

## Configuration

All config lives in `src/main/resources/application.properties`:

```properties
# H2 in-memory database (resets on every restart)
spring.datasource.url=jdbc:h2:mem:paymentdb;DB_CLOSE_DELAY=-1
spring.h2.console.enabled=true      # http://localhost:8080/h2-console, user sa, blank password

# Simulation knobs
sim.scheduling.enabled=true         # background jobs (tests turn this off)
sim.fx.spread=0.005
sim.fx.quote-ttl-seconds=30
sim.fees.percentage=0.015
sim.fees.flat-usd=2
sim.fees.our-surcharge-usd=15
sim.fees.intermediary-usd=10
sim.compliance.aml-threshold-usd=10000
sim.compliance.fuzzy-threshold=0.85
sim.compliance.velocity-max=5
sim.compliance.velocity-window-minutes=10
sim.settlement.delay-seconds=5
sim.settlement.failure-rate=0.05    # share of payments the beneficiary bank rejects
sim.settlement.cutoff=15:00
sim.treasury.topup-trigger=0.25

# Kafka (optional): publish payment status events
sim.kafka.enabled=false
sim.kafka.topic=payment-events
spring.kafka.bootstrap-servers=localhost:9092
```

To persist data across restarts, change the datasource to a file-based H2:
```properties
spring.datasource.url=jdbc:h2:file:./paymentdb
spring.jpa.hibernate.ddl-auto=update
```

---

## Known Limitations

These are intentional simplifications for a simulator:

| Limitation | Real-world equivalent |
|---|---|
| AML is rules only (threshold, velocity) | Real AML adds ML models and customer risk profiles |
| Sanctions list is a short fictional list | Real systems screen against OFAC/UN/EU/HMT lists |
| FX rates are seeded and drift randomly | Real rates come from market data feeds |
| Settlement takes seconds; cut-off only affects the value date | Real settlement runs through RTGS cycles |
| Rejections are unwound in place | Real returns travel back as pacs.004 |
| XML is checked for well-formedness, not against the official XSDs | CBPR+ usage guidelines and XSD validation |
| No authentication or authorisation | Production systems use OAuth2 / mTLS |
| H2 is in-memory (data lost on restart) | Production uses PostgreSQL / Oracle with migrations |
