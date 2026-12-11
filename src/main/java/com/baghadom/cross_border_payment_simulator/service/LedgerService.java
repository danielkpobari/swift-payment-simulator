package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.LedgerEntry;
import com.baghadom.cross_border_payment_simulator.repository.LedgerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** Double-entry ledger. A journal that does not balance per currency is refused. */
@Service
@RequiredArgsConstructor
public class LedgerService {

    private final LedgerRepository repo;

    public record Leg(String account, String direction, BigDecimal amount, String currency) {
        public static Leg dr(String account, BigDecimal amount, String currency) {
            return new Leg(account, "DR", amount, currency);
        }
        public static Leg cr(String account, BigDecimal amount, String currency) {
            return new Leg(account, "CR", amount, currency);
        }
    }

    @Transactional
    public UUID post(UUID txnId, String narrative, List<Leg> legs) {
        Map<String, BigDecimal> net = new HashMap<>();
        for (Leg leg : legs) {
            BigDecimal signed = "DR".equals(leg.direction()) ? leg.amount() : leg.amount().negate();
            net.merge(leg.currency(), signed, BigDecimal::add);
        }
        net.forEach((ccy, diff) -> {
            if (diff.signum() != 0) {
                throw new IllegalStateException("Unbalanced journal '" + narrative + "' in " + ccy + ": " + diff);
            }
        });

        UUID journalId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        for (Leg leg : legs) {
            if (leg.amount().signum() == 0) continue;
            LedgerEntry e = new LedgerEntry();
            e.setJournalId(journalId);
            e.setTxnId(txnId);
            e.setAccount(leg.account());
            e.setDirection(leg.direction());
            e.setAmount(leg.amount());
            e.setCurrency(leg.currency());
            e.setNarrative(narrative);
            e.setCreatedAt(now);
            repo.save(e);
        }
        return journalId;
    }

    /** Posts the mirror image of every entry of the transaction, so its net effect becomes zero. */
    @Transactional
    public void reverse(UUID txnId, String narrative) {
        List<Leg> legs = new ArrayList<>();
        for (LedgerEntry e : repo.findByTxnIdOrderByIdAsc(txnId)) {
            legs.add(new Leg(e.getAccount(), "DR".equals(e.getDirection()) ? "CR" : "DR", e.getAmount(), e.getCurrency()));
        }
        if (!legs.isEmpty()) post(txnId, "REVERSAL: " + narrative, legs);
    }

    public List<LedgerEntry> forTxn(UUID txnId) {
        return repo.findByTxnIdOrderByIdAsc(txnId);
    }

    /** Per account and currency: total debits, total credits and net (DR - CR). */
    public List<Map<String, Object>> trialBalance() {
        Map<String, BigDecimal[]> totals = new TreeMap<>();
        for (LedgerEntry e : repo.findAll()) {
            BigDecimal[] t = totals.computeIfAbsent(e.getAccount() + "|" + e.getCurrency(),
                    k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            if ("DR".equals(e.getDirection())) t[0] = t[0].add(e.getAmount());
            else t[1] = t[1].add(e.getAmount());
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        totals.forEach((key, t) -> {
            String[] parts = key.split("\\|");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("account", parts[0]);
            row.put("currency", parts[1]);
            row.put("debits", t[0]);
            row.put("credits", t[1]);
            row.put("net", t[0].subtract(t[1]));
            rows.add(row);
        });
        return rows;
    }
}
