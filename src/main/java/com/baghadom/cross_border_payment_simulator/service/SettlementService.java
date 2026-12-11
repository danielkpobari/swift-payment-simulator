package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.CrossBorderTxn;
import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import com.baghadom.cross_border_payment_simulator.repository.CrossBorderTxnRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Final leg: the beneficiary bank either credits the customer (pacs.002 ACCC) or rejects the
 * payment (pacs.002 RJCT AC04, closed account), in which case everything is unwound.
 * Replaces the old @Async + Thread.sleep: due payments are picked up by SimulationJobs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private final CrossBorderTxnRepository txnRepository;
    private final SwiftNetworkService swiftNetworkService;
    private final IsoMessageBuilder isoMessageBuilder;
    private final LedgerService ledgerService;
    private final ReversalService reversalService;
    private final PaymentEventPublisher eventPublisher;

    @Value("${sim.settlement.delay-seconds:5}")
    private long delaySeconds;

    @Value("${sim.settlement.failure-rate:0.05}")
    private double failureRate;

    @Value("${sim.settlement.cutoff:15:00}")
    private String cutoff;

    public LocalDateTime settleAfter(LocalDateTime acceptedAt) {
        return acceptedAt.plusSeconds(delaySeconds);
    }

    /** Same day before the cut-off, otherwise the next business day (weekends skipped). */
    public LocalDate valueDate(LocalDateTime now) {
        LocalDate date = now.toLocalDate();
        if (now.toLocalTime().isAfter(LocalTime.parse(cutoff))) date = date.plusDays(1);
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    public List<UUID> dueIds() {
        return txnRepository.findByStatusAndSettleAfterLessThanEqual("PENDING", LocalDateTime.now())
                .stream().map(CrossBorderTxn::getId).toList();
    }

    @Transactional
    public void settle(UUID txnId) {
        CrossBorderTxn txn = txnRepository.findById(txnId).orElse(null);
        if (txn == null || !"PENDING".equals(txn.getStatus())) return;

        List<SwiftMessage> messages = swiftNetworkService.getMessagesForTxn(txnId);
        SwiftMessage lastPacs008 = messages.stream()
                .filter(m -> "pacs.008".equals(m.getMessageType()))
                .reduce((a, b) -> b)
                .orElseThrow(() -> new IllegalStateException("No pacs.008 for " + txnId));

        boolean beneficiaryRejects = ThreadLocalRandom.current().nextDouble() < failureRate;
        String status = beneficiaryRejects ? "RJCT" : "ACCC";
        String reason = beneficiaryRejects ? "AC04" : null;

        String msgId = IsoMessageBuilder.newId("STS");
        String xml = isoMessageBuilder.buildPacs002(new IsoMessageBuilder.Pacs002(
                msgId, lastPacs008.getMsgRef(), txn.getEndToEndId(), lastPacs008.getTxRef(), txn.getId(),
                status, reason, txn.getReceiverBic(), lastPacs008.getSenderBic()));
        swiftNetworkService.record(txnId, "pacs.002", msgId, lastPacs008.getTxRef(), txn.getReceiverBic(),
                lastPacs008.getSenderBic(), txn.getCreditedAmount(), txn.getTargetCurrency(), status, reason, xml);

        if (beneficiaryRejects) {
            reversalService.reverse(txn, "Beneficiary bank rejected: AC04 closed account");
            txn.setStatus("REJECTED");
            txn.setStatusReason("AC04: beneficiary account closed at " + txn.getReceiverBic() + "; funds returned");
        } else {
            ledgerService.post(txnId, "Credit beneficiary", List.of(
                    LedgerService.Leg.dr("SUSPENSE:" + txn.getReceiverBic(), txn.getCreditedAmount(), txn.getTargetCurrency()),
                    LedgerService.Leg.cr("CUSTOMER:" + txn.getReceiver() + "@" + txn.getReceiverBic(),
                            txn.getCreditedAmount(), txn.getTargetCurrency())));
            txn.setStatus("SETTLED");
            txn.setStatusReason(null);
            txn.setSettledAt(LocalDateTime.now());
        }
        txnRepository.save(txn);
        eventPublisher.publish(txn);
        log.info("Settlement {} for txn {}", txn.getStatus(), txnId);
    }

    /** For tests and demos: 0.0 never fails, 1.0 always fails. */
    public void setFailureRate(double failureRate) {
        this.failureRate = failureRate;
    }
}
