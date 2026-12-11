package com.baghadom.cross_border_payment_simulator;

import com.baghadom.cross_border_payment_simulator.dto.CrossBorderRequest;
import com.baghadom.cross_border_payment_simulator.dto.CrossBorderResponse;
import com.baghadom.cross_border_payment_simulator.entity.FxQuote;
import com.baghadom.cross_border_payment_simulator.entity.LedgerEntry;
import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.FxQuoteRepository;
import com.baghadom.cross_border_payment_simulator.repository.LedgerRepository;
import com.baghadom.cross_border_payment_simulator.repository.NostroVostroRepository;
import com.baghadom.cross_border_payment_simulator.service.CrossBorderService;
import com.baghadom.cross_border_payment_simulator.service.QuoteService;
import com.baghadom.cross_border_payment_simulator.service.SettlementService;
import com.baghadom.cross_border_payment_simulator.service.SwiftNetworkService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end payment flows against the seeded network. Background jobs are off, so rates are the
 * seeded values and settlement only happens when a test calls it. Each test uses its own sender
 * name and checks balance deltas, so tests don't depend on each other.
 */
@SpringBootTest(properties = {
        "sim.scheduling.enabled=false",
        "sim.settlement.failure-rate=0.0",
        // own in-memory DB: other test contexts (with schedulers on) must not touch this one
        "spring.datasource.url=jdbc:h2:mem:flowtests;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class PaymentFlowTests {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired CrossBorderService service;
    @Autowired SettlementService settlementService;
    @Autowired QuoteService quoteService;
    @Autowired SwiftNetworkService swiftNetworkService;
    @Autowired NostroVostroRepository nostroRepository;
    @Autowired LedgerRepository ledgerRepository;
    @Autowired FxQuoteRepository quoteRepository;

    @AfterEach
    void resetFailureRate() {
        settlementService.setFailureRate(0.0);
    }

    // ── Happy path, FX, fees, ISO messages ───────────────────────────────────

    @Test
    void ngnToEurRoutesViaCitiAndMovesTheRightAmounts() throws Exception {
        BigDecimal gtbAtCiti = balance("GTBINGLA", "CITIUS33", "USD");
        BigDecimal citiAtDeut = balance("CITIUS33", "DEUTDEDB", "EUR");

        CrossBorderResponse r = service.process(
                request(unique("Ada & Sons <Lagos>"), "500000", "NGN", "EUR", "GTBINGLA", "DEUTDEDB", "SHA"), null);

        assertThat(r.getStatus()).isEqualTo("PENDING");
        assertThat(r.getRoute()).containsExactly("GTBINGLA>CITIUS33:USD", "CITIUS33>DEUTDEDB:EUR");
        // fee = 1.5% + USD 2 at 1538 = 7500 + 3076
        assertThat(r.getFee()).isEqualByComparingTo("10576.00");
        assertThat(r.getDebitAmount()).isEqualByComparingTo("510576.00");
        // rate = 0.00065 x 0.92 x (1 - 0.5% spread) = 0.00059501; 500000 x rate = 297.505 -> 297.50 (half-even)
        assertThat(r.getFxRate()).isEqualByComparingTo("0.00059501");
        assertThat(r.getConvertedAmount()).isEqualByComparingTo("297.50");
        // Citi (one intermediary) takes USD 10 = EUR 9.20
        assertThat(r.getIntermediaryCharges()).isEqualByComparingTo("9.20");
        assertThat(r.getCreditedAmount()).isEqualByComparingTo("288.30");

        // Bug 1: the stored pacs.008 is far longer than 255 characters
        assertThat(r.getIsoMessage()).hasSizeGreaterThan(1000);

        List<SwiftMessage> msgs = swiftNetworkService.getMessagesForTxn(r.getTxnId());
        assertThat(msgs).extracting(SwiftMessage::getMessageType)
                .containsExactly("pacs.008", "pacs.002", "pacs.008", "pacs.002");

        // Bugs 2 and 3: each pacs.008 is a real pacs.008 carrying that hop's amount and currency
        SwiftMessage hop1 = msgs.get(0);
        Document doc = parse(hop1.getIsoXml());
        assertThat(doc.getElementsByTagNameNS("*", "FIToFICstmrCdtTrf").getLength()).isEqualTo(1);
        Element settled = first(doc, "IntrBkSttlmAmt");
        assertThat(settled.getAttribute("Ccy")).isEqualTo("USD");
        assertThat(new BigDecimal(settled.getTextContent())).isEqualByComparingTo(hop1.getAmount());
        assertThat(first(doc, "ChrgBr").getTextContent()).isEqualTo("SHAR");
        assertThat(first(doc, "UETR").getTextContent()).isEqualTo(r.getTxnId().toString());
        assertThat(first(doc, "MsgId").getTextContent().length()).isLessThanOrEqualTo(35);
        assertThat(first(doc, "Nm").getTextContent()).startsWith("Ada & Sons <Lagos>"); // escaped, parsed back

        Document hop2 = parse(msgs.get(2).getIsoXml());
        assertThat(first(hop2, "IntrBkSttlmAmt").getAttribute("Ccy")).isEqualTo("EUR");
        assertThat(new BigDecimal(first(hop2, "IntrBkSttlmAmt").getTextContent())).isEqualByComparingTo("288.30");
        assertThat(parse(msgs.get(1).getIsoXml()).getElementsByTagNameNS("*", "FIToFIPmtStsRpt").getLength()).isEqualTo(1);

        // Bug 4: both nostros on the route are debited, in their own currency
        assertThat(balance("GTBINGLA", "CITIUS33", "USD")).isEqualByComparingTo(gtbAtCiti.subtract(hop1.getAmount()));
        assertThat(balance("CITIUS33", "DEUTDEDB", "EUR")).isEqualByComparingTo(citiAtDeut.subtract(new BigDecimal("288.30")));

        // Bug 5: every journal balances
        assertBalancedPerCurrency(r.getTxnId());
    }

    @Test
    void smallNgnPaymentIsNotHeldForAml() {
        // Bug 7: NGN 50,000 is about USD 32, far below the USD 10,000 threshold
        CrossBorderResponse r = service.process(
                request(unique("userA"), "50000", "NGN", "GBP", "GTBINGLA", "BARCGB22", null), null);
        assertThat(r.getStatus()).isEqualTo("PENDING");
        assertThat(r.getRoute()).containsExactly("GTBINGLA>BARCGB22:GBP"); // direct GBP line
        assertThat(r.getIntermediaryCharges()).isEqualByComparingTo("0");
    }

    @Test
    void chargeBearerChangesWhoPays() {
        CrossBorderResponse our = service.process(
                request(unique("our"), "1000", "USD", "EUR", "GTBINGLA", "DEUTDEDB", "OUR"), null);
        assertThat(our.getFee()).isEqualByComparingTo("32.00");          // 15 + 2 + 15 surcharge
        assertThat(our.getDebitAmount()).isEqualByComparingTo("1032.00");
        assertThat(our.getIntermediaryCharges()).isEqualByComparingTo("0");
        assertThat(our.getCreditedAmount()).isEqualByComparingTo("915.40"); // 1000 x 0.92 x 0.995

        CrossBorderResponse ben = service.process(
                request(unique("ben"), "1000", "USD", "EUR", "GTBINGLA", "DEUTDEDB", "BEN"), null);
        assertThat(ben.getFee()).isEqualByComparingTo("17.00");
        assertThat(ben.getDebitAmount()).isEqualByComparingTo("1000.00");
        assertThat(ben.getConvertedAmount()).isEqualByComparingTo("899.84"); // 983 x 0.9154
        assertThat(ben.getCreditedAmount()).isEqualByComparingTo("890.64");  // minus EUR 9.20 at Citi
        assertBalancedPerCurrency(ben.getTxnId());
    }

    // ── Quotes and idempotency ───────────────────────────────────────────────

    @Test
    void firmQuoteIsHonouredAndSingleUse() throws Exception {
        String body = """
                {"amount":250,"sourceCurrency":"USD","targetCurrency":"GBP","chargeBearer":"SHA"}""";
        JsonNode quote = objectMapper.readTree(mvc.perform(post("/api/fx/quote")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        UUID quoteId = UUID.fromString(quote.get("id").asText());

        CrossBorderRequest req = request(unique("quoted"), "250", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA");
        req.setQuoteId(quoteId);
        CrossBorderResponse r = service.process(req, null);
        assertThat(r.getFxRate()).isEqualByComparingTo(quote.get("customerRate").decimalValue());
        assertThat(r.getQuoteId()).isEqualTo(quoteId);

        assertThatThrownBy(() -> service.process(req, null))
                .isInstanceOf(PaymentException.class).hasFieldOrPropertyWithValue("code", "QUOTE_USED");
    }

    @Test
    void expiredQuoteIsRefused() {
        FxQuote q = quoteService.create("USD", "GBP", new BigDecimal("100"), "SHA");
        q.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        quoteRepository.save(q);

        CrossBorderRequest req = request(unique("late"), "100", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA");
        req.setQuoteId(q.getId());
        assertThatThrownBy(() -> service.process(req, null))
                .isInstanceOf(PaymentException.class).hasFieldOrPropertyWithValue("code", "QUOTE_EXPIRED");
    }

    @Test
    void sameIdempotencyKeyNeverPaysTwice() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = objectMapper.writeValueAsString(
                request(unique("retry"), "100", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA"));
        BigDecimal before = balance("CHASUS33", "HSBCGB2L", "GBP");

        String first = mvc.perform(post("/api/cross-border/send").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayed").value(false))
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(post("/api/cross-border/send").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayed").value(true))
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(second).get("txnId")).isEqualTo(objectMapper.readTree(first).get("txnId"));
        BigDecimal credited = objectMapper.readTree(first).get("creditedAmount").decimalValue();
        assertThat(balance("CHASUS33", "HSBCGB2L", "GBP")).isEqualByComparingTo(before.subtract(credited));
    }

    // ── Compliance ───────────────────────────────────────────────────────────

    @Test
    void largePaymentIsHeldThenReleased() {
        CrossBorderResponse held = service.process(
                request(unique("bigspender"), "20000", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA"), null);
        assertThat(held.getStatus()).isEqualTo("ON_HOLD");
        assertThat(held.getStatusReason()).startsWith("AML_THRESHOLD");
        assertThat(held.getSwiftHops()).isEmpty();
        assertThat(ledgerRepository.findByTxnIdOrderByIdAsc(held.getTxnId())).isEmpty();

        CrossBorderResponse released = service.releaseHold(held.getTxnId());
        assertThat(released.getStatus()).isEqualTo("PENDING");
        assertThat(released.getSwiftHops()).isNotEmpty();
    }

    @Test
    void exactSanctionsMatchIsRejectedWith422() throws Exception {
        String body = objectMapper.writeValueAsString(
                request("Blocked Entity Ltd", "100", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA"));
        mvc.perform(post("/api/cross-border/send").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.statusReason").value(org.hamcrest.Matchers.startsWith("RR04")));
    }

    @Test
    void nearSanctionsMatchIsHeldForReview() {
        CrossBorderRequest req = request(unique("sender"), "100", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA");
        req.setReceiver("Darkwater Tradin");
        CrossBorderResponse r = service.process(req, null);
        assertThat(r.getStatus()).isEqualTo("ON_HOLD");
        assertThat(r.getStatusReason()).startsWith("SANCTIONS_POSSIBLE_MATCH");
    }

    // ── Liquidity failure and unwinding ──────────────────────────────────────

    @Test
    void insufficientNostroRejectsWithAm04AndRefundsEverything() {
        BigDecimal before = balance("CITIUS33", "BARCGB22", "GBP"); // 3,000,000 GBP
        CrossBorderResponse held = service.process(
                request(unique("whale"), "5000000", "USD", "GBP", "CITIUS33", "BARCGB22", "SHA"), null);
        assertThat(held.getStatus()).isEqualTo("ON_HOLD");

        CrossBorderResponse r = service.releaseHold(held.getTxnId());
        assertThat(r.getStatus()).isEqualTo("REJECTED");
        assertThat(r.getStatusReason()).startsWith("AM04");
        assertThat(balance("CITIUS33", "BARCGB22", "GBP")).isEqualByComparingTo(before);
        assertThat(r.getSwiftHops()).anyMatch(m -> "RJCT".equals(m.getStatus()) && "AM04".equals(m.getReasonCode()));
        assertEveryAccountNetsToZero(r.getTxnId());
    }

    // ── Settlement ───────────────────────────────────────────────────────────

    @Test
    void settlementCreditsBeneficiaryAndClearsSuspense() {
        CrossBorderResponse r = service.process(
                request(unique("settle"), "500000", "NGN", "EUR", "GTBINGLA", "DEUTDEDB", "SHA"), null);
        settlementService.settle(r.getTxnId());

        CrossBorderResponse settled = service.get(r.getTxnId());
        assertThat(settled.getStatus()).isEqualTo("SETTLED");
        SwiftMessage last = settled.getSwiftHops().get(settled.getSwiftHops().size() - 1);
        assertThat(last.getMessageType()).isEqualTo("pacs.002");
        assertThat(last.getStatus()).isEqualTo("ACCC");

        Map<String, BigDecimal> net = netByAccount(r.getTxnId());
        net.forEach((account, value) -> {
            if (account.startsWith("SUSPENSE:")) assertThat(value).as(account).isEqualByComparingTo("0");
        });
        assertBalancedPerCurrency(r.getTxnId());
    }

    @Test
    void beneficiaryRejectionUnwindsThePayment() {
        BigDecimal gtbAtCiti = balance("GTBINGLA", "CITIUS33", "USD");
        BigDecimal citiAtDeut = balance("CITIUS33", "DEUTDEDB", "EUR");
        CrossBorderResponse r = service.process(
                request(unique("bounce"), "500000", "NGN", "EUR", "GTBINGLA", "DEUTDEDB", "SHA"), null);

        settlementService.setFailureRate(1.0);
        settlementService.settle(r.getTxnId());

        CrossBorderResponse after = service.get(r.getTxnId());
        assertThat(after.getStatus()).isEqualTo("REJECTED");
        assertThat(after.getStatusReason()).startsWith("AC04");
        assertThat(balance("GTBINGLA", "CITIUS33", "USD")).isEqualByComparingTo(gtbAtCiti);
        assertThat(balance("CITIUS33", "DEUTDEDB", "EUR")).isEqualByComparingTo(citiAtDeut);
        assertEveryAccountNetsToZero(r.getTxnId());
    }

    // ── Recall ───────────────────────────────────────────────────────────────

    @Test
    void recallInFlightIsAcceptedAndRefunded() throws Exception {
        BigDecimal before = balance("CHASUS33", "HSBCGB2L", "GBP");
        CrossBorderResponse r = service.process(
                request(unique("oops"), "300", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA"), null);

        CrossBorderResponse recalled = service.recall(r.getTxnId(), "DUPL");
        assertThat(recalled.getStatus()).isEqualTo("CANCELLED");
        assertThat(recalled.getSwiftHops()).extracting(SwiftMessage::getMessageType).contains("camt.056", "camt.029");
        SwiftMessage answer = recalled.getSwiftHops().get(recalled.getSwiftHops().size() - 1);
        assertThat(answer.getStatus()).isEqualTo("CNCL");
        assertThat(parse(answer.getIsoXml()).getElementsByTagNameNS("*", "RsltnOfInvstgtn").getLength()).isEqualTo(1);
        assertThat(balance("CHASUS33", "HSBCGB2L", "GBP")).isEqualByComparingTo(before);
        assertEveryAccountNetsToZero(r.getTxnId());
    }

    @Test
    void recallAfterSettlementIsRefusedByBeneficiaryBank() {
        CrossBorderResponse r = service.process(
                request(unique("late-recall"), "300", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA"), null);
        settlementService.settle(r.getTxnId());

        CrossBorderResponse recalled = service.recall(r.getTxnId(), "CUST");
        assertThat(recalled.getStatus()).isEqualTo("SETTLED");
        SwiftMessage answer = recalled.getSwiftHops().get(recalled.getSwiftHops().size() - 1);
        assertThat(answer.getMessageType()).isEqualTo("camt.029");
        assertThat(answer.getStatus()).isEqualTo("RJCR");
    }

    // ── Validation and errors ────────────────────────────────────────────────

    @Test
    void invalidBicIsRejectedWith400() throws Exception {
        String body = objectMapper.writeValueAsString(
                request(unique("x"), "100", "USD", "GBP", "CITIVUS33", "HSBCGB2L", "SHA")); // 9 chars
        mvc.perform(post("/api/cross-border/send").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fields.senderBic").exists());
    }

    @Test
    void noRouteInTargetCurrencyIsRejectedWith422() throws Exception {
        String body = objectMapper.writeValueAsString(
                request(unique("x"), "100", "NGN", "USD", "GTBINGLA", "BARCGB22", "SHA")); // Barclays only takes GBP here
        mvc.perform(post("/api/cross-border/send").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NO_ROUTE"));
    }

    @Test
    void malformedIbanIsRejected() {
        CrossBorderRequest req = request(unique("iban"), "100", "USD", "GBP", "CHASUS33", "HSBCGB2L", "SHA");
        req.setCreditorAccount("GB00NWBK60161331926819");
        assertThatThrownBy(() -> service.process(req, null))
                .isInstanceOf(PaymentException.class).hasFieldOrPropertyWithValue("code", "INVALID_IBAN");

        req.setCreditorAccount("GB29NWBK60161331926819");
        assertThat(service.process(req, null).getIsoMessage()).contains("<IBAN>GB29NWBK60161331926819</IBAN>");
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private static CrossBorderRequest request(String sender, String amount, String src, String tgt,
                                              String senderBic, String receiverBic, String chargeBearer) {
        CrossBorderRequest r = new CrossBorderRequest();
        r.setSender(sender);
        r.setReceiver("Beneficiary " + sender);
        r.setAmount(new BigDecimal(amount));
        r.setSourceCurrency(src);
        r.setTargetCurrency(tgt);
        r.setSenderBic(senderBic);
        r.setReceiverBic(receiverBic);
        r.setChargeBearer(chargeBearer);
        return r;
    }

    private static String unique(String name) {
        return name + " " + UUID.randomUUID().toString().substring(0, 6);
    }

    private BigDecimal balance(String owner, String correspondent, String currency) {
        return nostroRepository.findByOwnerBicAndCorrespondentBicAndCurrency(owner, correspondent, currency)
                .orElseThrow().getBalance();
    }

    private Map<String, BigDecimal> netByAccount(UUID txnId) {
        Map<String, BigDecimal> net = new HashMap<>();
        for (LedgerEntry e : ledgerRepository.findByTxnIdOrderByIdAsc(txnId)) {
            BigDecimal signed = "DR".equals(e.getDirection()) ? e.getAmount() : e.getAmount().negate();
            net.merge(e.getAccount() + " " + e.getCurrency(), signed, BigDecimal::add);
        }
        return net;
    }

    private void assertBalancedPerCurrency(UUID txnId) {
        Map<String, BigDecimal> perCurrency = new HashMap<>();
        List<LedgerEntry> entries = ledgerRepository.findByTxnIdOrderByIdAsc(txnId);
        assertThat(entries).isNotEmpty();
        for (LedgerEntry e : entries) {
            BigDecimal signed = "DR".equals(e.getDirection()) ? e.getAmount() : e.getAmount().negate();
            perCurrency.merge(e.getCurrency(), signed, BigDecimal::add);
        }
        perCurrency.forEach((ccy, v) -> assertThat(v).as("ledger balance in " + ccy).isEqualByComparingTo("0"));
    }

    private void assertEveryAccountNetsToZero(UUID txnId) {
        netByAccount(txnId).forEach((account, v) -> assertThat(v).as(account).isEqualByComparingTo("0"));
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static Element first(Document doc, String localName) {
        return (Element) doc.getElementsByTagNameNS("*", localName).item(0);
    }
}
