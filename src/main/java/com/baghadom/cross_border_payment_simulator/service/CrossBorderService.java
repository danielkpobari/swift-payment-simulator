package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.dto.CrossBorderRequest;
import com.baghadom.cross_border_payment_simulator.dto.CrossBorderResponse;
import com.baghadom.cross_border_payment_simulator.entity.CrossBorderTxn;
import com.baghadom.cross_border_payment_simulator.entity.FxQuote;
import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.CrossBorderTxnRepository;
import com.baghadom.cross_border_payment_simulator.service.LedgerService.Leg;
import com.baghadom.cross_border_payment_simulator.service.RoutingService.Hop;
import com.baghadom.cross_border_payment_simulator.util.ChargeBearer;
import com.baghadom.cross_border_payment_simulator.util.Iban;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Payment lifecycle:
 *   1. idempotency check        5. compliance screening (CLEAR / HOLD / BLOCK)
 *   2. validate banks and route  6. execute hop by hop: debit nostro, post ledger, pacs.008 + pacs.002
 *   3. lock FX quote and fees    7. settlement (SettlementService) or recall (camt.056 / camt.029)
 *   4. intermediary charges
 * Everything runs in one database transaction; a business rejection is recorded, not rolled back.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrossBorderService {

    private final FxService fxService;
    private final FeeService feeService;
    private final QuoteService quoteService;
    private final ComplianceService complianceService;
    private final RoutingService routingService;
    private final NostroVostroService nostroService;
    private final LedgerService ledgerService;
    private final IsoMessageBuilder isoMessageBuilder;
    private final SwiftNetworkService swiftNetworkService;
    private final SettlementService settlementService;
    private final ReversalService reversalService;
    private final PaymentEventPublisher eventPublisher;
    private final CrossBorderTxnRepository txnRepository;

    @Transactional
    public CrossBorderResponse process(CrossBorderRequest req, String idempotencyKey) {
        // 1. Idempotency: the same key always returns the original payment, never a second one
        if (idempotencyKey != null) {
            if (idempotencyKey.isBlank() || idempotencyKey.length() > 64) {
                throw PaymentException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 1-64 characters");
            }
            var existing = txnRepository.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                CrossBorderResponse replay = toResponse(existing.get());
                replay.setReplayed(true);
                return replay;
            }
        }

        String chargeBearer = ChargeBearer.normalize(req.getChargeBearer());
        String source = req.getSourceCurrency();
        String target = req.getTargetCurrency();
        validateAccounts(req);

        // 2. Route through the correspondent network
        List<Hop> hops = routingService.resolve(req.getSenderBic(), req.getReceiverBic(), target);

        // 3. FX quote (locked rate) and sender fee
        FxQuote quote = req.getQuoteId() != null
                ? quoteService.consume(req.getQuoteId(), source, target, req.getAmount(), chargeBearer)
                : quoteService.createAndConsume(source, target, req.getAmount(), chargeBearer);

        // 4. Intermediary charges (SHA/BEN): each agent between sender and receiver bank takes one
        BigDecimal agentCharge = feeService.intermediaryCharge(chargeBearer, target);
        BigDecimal intermediaryCharges = agentCharge.multiply(BigDecimal.valueOf(hops.size() - 1L));
        BigDecimal credited = quote.getConvertedAmount().subtract(intermediaryCharges);
        if (credited.signum() <= 0) {
            throw PaymentException.unprocessable("CHARGES_EXCEED_AMOUNT",
                    "Intermediary charges of " + intermediaryCharges + " " + target + " exceed the converted amount");
        }

        // 5. Compliance, screened before the payment is stored so velocity counts only earlier payments
        ComplianceService.Screening screening = complianceService.screen(
                req.getSender(), req.getReceiver(), quote.getUsdEquivalent());

        CrossBorderTxn txn = new CrossBorderTxn();
        txn.setIdempotencyKey(idempotencyKey);
        txn.setQuoteId(quote.getId());
        txn.setSourceCurrency(source);
        txn.setTargetCurrency(target);
        txn.setAmount(req.getAmount());
        txn.setFee(quote.getFee());
        txn.setDebitAmount(quote.getDebitAmount());
        txn.setPrincipalAmount(quote.getPrincipalAmount());
        txn.setUsdEquivalent(quote.getUsdEquivalent());
        txn.setFxRate(quote.getCustomerRate());
        txn.setMidRate(quote.getMidRate());
        txn.setConvertedAmount(quote.getConvertedAmount());
        txn.setAgentCharge(agentCharge);
        txn.setIntermediaryCharges(intermediaryCharges);
        txn.setCreditedAmount(credited);
        txn.setChargeBearer(chargeBearer);
        txn.setSender(req.getSender());
        txn.setReceiver(req.getReceiver());
        txn.setSenderBic(req.getSenderBic());
        txn.setReceiverBic(req.getReceiverBic());
        txn.setDebtorAccount(req.getDebtorAccount());
        txn.setCreditorAccount(req.getCreditorAccount());
        txn.setPurposeCode(req.getPurposeCode());
        txn.setRemittanceInfo(req.getRemittanceInfo());
        txn.setRoute(RoutingService.encode(hops));
        txn.setEndToEndId(IsoMessageBuilder.newId("E2E"));
        txn.setValueDate(settlementService.valueDate(LocalDateTime.now()));

        if (screening.isBlock()) {
            txn.setStatus("REJECTED");
            txn.setStatusReason(screening.code() + ": " + screening.reason());
        } else if (screening.isHold()) {
            txn.setStatus("ON_HOLD");
            txn.setStatusReason(screening.code() + ": " + screening.reason());
        } else {
            txn.setStatus("RECEIVED");
        }
        txn = txnRepository.save(txn);

        if (screening.isClear()) {
            txn = execute(txn);
        } else {
            eventPublisher.publish(txn);
        }
        return toResponse(txn);
    }

    /**
     * Moves the money hop by hop. All accounts on the route are locked first; if a correspondent
     * cannot cover its leg it rejects with AM04 and the hops already done are unwound.
     */
    @Transactional
    public CrossBorderTxn execute(CrossBorderTxn txn) {
        List<Hop> hops = RoutingService.decode(txn.getRoute());
        nostroService.lockRoute(hops);

        UUID id = txn.getId();
        String source = txn.getSourceCurrency();
        String target = txn.getTargetCurrency();
        String senderBic = txn.getSenderBic();

        // Customer debited at the sender bank: fee to income, principal to the bank's FX position
        ledgerService.post(id, "Debit customer", List.of(
                Leg.dr("CUSTOMER:" + txn.getSender() + "@" + senderBic, txn.getDebitAmount(), source),
                Leg.cr("FEE_INCOME:" + senderBic, txn.getFee(), source),
                Leg.cr("FX_POSITION:" + senderBic, txn.getPrincipalAmount(), source)));

        List<String> intermediaries = new ArrayList<>();
        for (int i = 0; i < hops.size() - 1; i++) intermediaries.add(hops.get(i).to());

        List<IsoMessageBuilder.Charge> charges = new ArrayList<>();
        if ("BEN".equals(txn.getChargeBearer())) {
            charges.add(new IsoMessageBuilder.Charge(txn.getFee(), source, senderBic));
        }

        BigDecimal flow = txn.getConvertedAmount(); // value in flight, in the target currency
        for (int i = 0; i < hops.size(); i++) {
            Hop hop = hops.get(i);
            boolean lastHop = i == hops.size() - 1;
            String ccy = hop.currency();
            BigDecimal hopAmount = ccy.equals(target) ? flow : fxService.convertMid(flow, target, ccy);

            String msgId = IsoMessageBuilder.newId("MSG");
            String txId = IsoMessageBuilder.newId("TX" + (i + 1));
            String pacs008 = isoMessageBuilder.buildPacs008(new IsoMessageBuilder.Pacs008(
                    msgId, txId, txn.getEndToEndId(), txId, id,
                    hopAmount, ccy, txn.getValueDate(),
                    txn.getAmount(), source,
                    ccy.equals(target) ? txn.getFxRate() : fxService.crossRate(source, ccy),
                    ChargeBearer.toIso(txn.getChargeBearer()), List.copyOf(charges),
                    hop.from(), hop.to(), intermediaries,
                    txn.getSender(), accountOrDefault(txn.getDebtorAccount(), txn.getSender()), senderBic,
                    txn.getReceiverBic(), txn.getReceiver(),
                    accountOrDefault(txn.getCreditorAccount(), txn.getReceiver()),
                    txn.getPurposeCode(), txn.getRemittanceInfo()));
            SwiftMessage sent = swiftNetworkService.record(id, "pacs.008", msgId, txId, hop.from(), hop.to(),
                    hopAmount, ccy, "SENT", null, pacs008);
            if (i == 0) txn.setIsoMessage(pacs008);

            if (!nostroService.tryDebit(hop.from(), hop.to(), ccy, hopAmount)) {
                sent.setStatus("RJCT");
                swiftNetworkService.save(sent);
                statusReport(txn, msgId, txId, hop.to(), hop.from(), hopAmount, ccy, "RJCT", "AM04");
                reversalService.reverse(txn, "AM04 at " + hop.from() + "@" + hop.to());
                txn.setStatus("REJECTED");
                txn.setStatusReason("AM04: insufficient funds on nostro " + hop.from() + "@" + hop.to()
                        + " [" + ccy + "] for " + hopAmount + "; customer refunded");
                txn = txnRepository.save(txn);
                eventPublisher.publish(txn);
                return txn;
            }

            // Sender side: nostro asset down. Correspondent side: vostro liability down, funds in suspense.
            ledgerService.post(id, "Hop " + (i + 1) + " " + hop.from() + " -> " + hop.to(), List.of(
                    Leg.dr("FX_POSITION:" + hop.from(), hopAmount, ccy),
                    Leg.cr("NOSTRO:" + hop.from() + "@" + hop.to(), hopAmount, ccy),
                    Leg.dr("VOSTRO:" + hop.from() + "@" + hop.to(), hopAmount, ccy),
                    Leg.cr("SUSPENSE:" + hop.to(), hopAmount, ccy)));
            statusReport(txn, msgId, txId, hop.to(), hop.from(), hopAmount, ccy, "ACSP", null);

            if (!lastHop) {
                // Intermediary takes its charge (SHA/BEN) and passes the rest on via its FX position
                BigDecimal charge = ccy.equals(target)
                        ? txn.getAgentCharge()
                        : fxService.convertMid(txn.getAgentCharge(), target, ccy);
                ledgerService.post(id, "Intermediary " + hop.to(), List.of(
                        Leg.dr("SUSPENSE:" + hop.to(), hopAmount, ccy),
                        Leg.cr("FEE_INCOME:" + hop.to(), charge, ccy),
                        Leg.cr("FX_POSITION:" + hop.to(), hopAmount.subtract(charge), ccy)));
                if (txn.getAgentCharge().signum() > 0) {
                    charges.add(new IsoMessageBuilder.Charge(txn.getAgentCharge(), target, hop.to()));
                }
                flow = flow.subtract(txn.getAgentCharge());
            }
        }

        txn.setStatus("PENDING");
        txn.setStatusReason(null);
        txn.setSettleAfter(settlementService.settleAfter(LocalDateTime.now()));
        txn = txnRepository.save(txn);
        eventPublisher.publish(txn);
        return txn;
    }

    // ── Compliance desk ────────────────────────────────────────────────────────

    @Transactional
    public CrossBorderResponse releaseHold(UUID txnId) {
        CrossBorderTxn txn = requireStatus(txnId, "ON_HOLD");
        log.info("Compliance released {}", txnId);
        return toResponse(execute(txn));
    }

    @Transactional
    public CrossBorderResponse rejectHold(UUID txnId) {
        CrossBorderTxn txn = requireStatus(txnId, "ON_HOLD");
        txn.setStatus("REJECTED");
        txn.setStatusReason("Rejected by compliance officer (" + txn.getStatusReason() + ")");
        txn = txnRepository.save(txn);
        eventPublisher.publish(txn);
        return toResponse(txn);
    }

    public List<CrossBorderTxn> holds() {
        return txnRepository.findByStatusOrderByCreatedAtAsc("ON_HOLD");
    }

    // ── Recall (camt.056 -> camt.029) ─────────────────────────────────────────

    /**
     * In flight (PENDING): the next agent accepts the cancellation, funds come back (CNCL).
     * Already SETTLED: the beneficiary bank refuses (RJCR, CUST) and the payment stands.
     */
    @Transactional
    public CrossBorderResponse recall(UUID txnId, String reasonCode) {
        CrossBorderTxn txn = find(txnId);
        boolean inFlight = "PENDING".equals(txn.getStatus());
        if (!inFlight && !"SETTLED".equals(txn.getStatus())) {
            throw PaymentException.conflict("RECALL_NOT_ALLOWED",
                    "Only PENDING or SETTLED payments can be recalled; this one is " + txn.getStatus());
        }

        SwiftMessage firstPacs008 = swiftNetworkService.getMessagesForTxn(txnId).stream()
                .filter(m -> "pacs.008".equals(m.getMessageType()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No pacs.008 for " + txnId));
        String sender = txn.getSenderBic();
        String assignee = inFlight ? firstPacs008.getReceiverBic() : txn.getReceiverBic();
        String caseId = IsoMessageBuilder.newId("CASE");

        String reqId = IsoMessageBuilder.newId("CXL");
        String camt056 = isoMessageBuilder.buildCamt056(new IsoMessageBuilder.Camt056(
                reqId, caseId, sender, assignee, firstPacs008.getMsgRef(), txn.getEndToEndId(),
                firstPacs008.getTxRef(), txnId, firstPacs008.getAmount(), firstPacs008.getCurrency(),
                txn.getValueDate(), reasonCode));
        swiftNetworkService.record(txnId, "camt.056", reqId, firstPacs008.getTxRef(), sender, assignee,
                firstPacs008.getAmount(), firstPacs008.getCurrency(), "PDCR", reasonCode, camt056);

        String rejectReason = inFlight ? null : "CUST";
        String respId = IsoMessageBuilder.newId("RES");
        String camt029 = isoMessageBuilder.buildCamt029(new IsoMessageBuilder.Camt029(
                respId, caseId, sender, assignee, sender, txn.getEndToEndId(), firstPacs008.getTxRef(), txnId,
                inFlight, rejectReason));
        swiftNetworkService.record(txnId, "camt.029", respId, firstPacs008.getTxRef(), assignee, sender,
                firstPacs008.getAmount(), firstPacs008.getCurrency(), inFlight ? "CNCL" : "RJCR", rejectReason, camt029);

        if (inFlight) {
            reversalService.reverse(txn, "Recall " + reasonCode);
            txn.setStatus("CANCELLED");
            txn.setStatusReason("Recalled by sender (" + reasonCode + "); funds returned");
        } else {
            txn.setStatusReason("Recall (" + reasonCode + ") rejected by " + assignee
                    + " (CUST: beneficiary did not agree to return funds)");
        }
        txn = txnRepository.save(txn);
        eventPublisher.publish(txn);
        return toResponse(txn);
    }

    // ── Queries ────────────────────────────────────────────────────────────────

    public CrossBorderResponse get(UUID txnId) {
        return toResponse(find(txnId));
    }

    public CrossBorderResponse toResponse(CrossBorderTxn txn) {
        return CrossBorderResponse.builder()
                .txnId(txn.getId())
                .uetr(txn.getId().toString())
                .status(txn.getStatus())
                .statusReason(txn.getStatusReason())
                .chargeBearer(txn.getChargeBearer())
                .debitAmount(txn.getDebitAmount())
                .fee(txn.getFee())
                .fxRate(txn.getFxRate())
                .convertedAmount(txn.getConvertedAmount())
                .intermediaryCharges(txn.getIntermediaryCharges())
                .creditedAmount(txn.getCreditedAmount())
                .valueDate(txn.getValueDate())
                .route(RoutingService.decode(txn.getRoute()).stream().map(Hop::toString).toList())
                .quoteId(txn.getQuoteId())
                .isoMessage(txn.getIsoMessage())
                .swiftHops(swiftNetworkService.getMessagesForTxn(txn.getId()))
                .build();
    }

    private CrossBorderTxn find(UUID txnId) {
        return txnRepository.findById(txnId)
                .orElseThrow(() -> PaymentException.notFound("TXN_NOT_FOUND", "Unknown transaction " + txnId));
    }

    private CrossBorderTxn requireStatus(UUID txnId, String status) {
        CrossBorderTxn txn = find(txnId);
        if (!status.equals(txn.getStatus())) {
            throw PaymentException.conflict("INVALID_STATE", "Transaction is " + txn.getStatus() + ", expected " + status);
        }
        return txn;
    }

    private void statusReport(CrossBorderTxn txn, String originalMsgId, String originalTxId, String from, String to,
                              BigDecimal amount, String ccy, String status, String reason) {
        String msgId = IsoMessageBuilder.newId("STS");
        String xml = isoMessageBuilder.buildPacs002(new IsoMessageBuilder.Pacs002(
                msgId, originalMsgId, txn.getEndToEndId(), originalTxId, txn.getId(), status, reason, from, to));
        swiftNetworkService.record(txn.getId(), "pacs.002", msgId, originalTxId, from, to, amount, ccy, status, reason, xml);
    }

    /** EUR and GBP beneficiaries are addressed by IBAN; reject a malformed one before anything moves. */
    private static void validateAccounts(CrossBorderRequest req) {
        for (String account : new String[]{req.getDebtorAccount(), req.getCreditorAccount()}) {
            if (account != null && account.replace(" ", "").matches("^[A-Za-z]{2}[0-9]{2}.*") && !Iban.isValid(account)) {
                throw PaymentException.badRequest("INVALID_IBAN", "Account " + account + " looks like an IBAN but fails the check digits");
            }
        }
    }

    private static String accountOrDefault(String account, String name) {
        return account != null ? account : "ACC-" + name.toUpperCase().replaceAll("[^A-Z0-9]", "");
    }
}
