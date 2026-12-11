package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.repository.CrossBorderTxnRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Screening before a payment leaves the bank:
 *  - sanctions: exact (normalised) name match on sender or receiver -> BLOCK
 *  - sanctions: fuzzy match above the threshold -> HOLD for a compliance officer
 *  - AML: USD equivalent above the threshold -> HOLD (the old rule compared raw NGN to 10,000)
 *  - velocity: too many payments from one sender in a short window -> HOLD (structuring)
 */
@Service
@RequiredArgsConstructor
public class ComplianceService {

    /** Fictional watch-list. Real systems screen against OFAC/UN/EU/HMT lists. */
    private static final List<String> SANCTIONS_LIST = List.of(
            "sanctioned_user",
            "blocked_entity",
            "Darkwater Trading Ltd",
            "Globex Shell Corporation",
            "Ivan Kovalenko Petrov");

    private final CrossBorderTxnRepository txnRepository;

    @Value("${sim.compliance.aml-threshold-usd:10000}")
    private BigDecimal amlThresholdUsd;

    @Value("${sim.compliance.fuzzy-threshold:0.85}")
    private double fuzzyThreshold;

    @Value("${sim.compliance.velocity-max:5}")
    private long velocityMax;

    @Value("${sim.compliance.velocity-window-minutes:10}")
    private long velocityWindowMinutes;

    public record Screening(String decision, String code, String reason) {
        public static Screening clear() { return new Screening("CLEAR", null, null); }
        public boolean isClear() { return "CLEAR".equals(decision); }
        public boolean isHold() { return "HOLD".equals(decision); }
        public boolean isBlock() { return "BLOCK".equals(decision); }
    }

    public Screening screen(String sender, String receiver, BigDecimal usdEquivalent) {
        for (String party : List.of(sender, receiver)) {
            String name = normalize(party);
            for (String listed : SANCTIONS_LIST) {
                String entry = normalize(listed);
                if (name.equals(entry)) {
                    return new Screening("BLOCK", "RR04",
                            "Sanctions match: '" + party + "' is on the watch-list");
                }
                double score = similarity(name, entry);
                if (score >= fuzzyThreshold) {
                    return new Screening("HOLD", "SANCTIONS_POSSIBLE_MATCH", String.format(
                            "Possible sanctions match: '%s' ~ '%s' (score %.2f)", party, listed, score));
                }
            }
        }

        if (usdEquivalent.compareTo(amlThresholdUsd) > 0) {
            return new Screening("HOLD", "AML_THRESHOLD",
                    "USD equivalent " + usdEquivalent + " exceeds AML review threshold of " + amlThresholdUsd);
        }

        long recent = txnRepository.countBySenderAndCreatedAtAfter(
                sender, LocalDateTime.now().minusMinutes(velocityWindowMinutes));
        if (recent >= velocityMax) {
            return new Screening("HOLD", "VELOCITY",
                    sender + " sent " + recent + " payments in the last " + velocityWindowMinutes + " minutes");
        }
        return Screening.clear();
    }

    /** Lower case, punctuation to spaces, drop company suffixes. */
    static String normalize(String name) {
        return name.toLowerCase()
                .replaceAll("[^a-z0-9]+", " ")
                .replaceAll("\\b(ltd|limited|inc|corp|corporation|plc|llc|fze|co)\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /** 1 - Levenshtein distance / longer length. */
    static double similarity(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) return 1.0;
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return 1.0 - (double) prev[b.length()] / Math.max(a.length(), b.length());
    }
}
