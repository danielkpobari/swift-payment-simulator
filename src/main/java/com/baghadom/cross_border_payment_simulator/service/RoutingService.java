package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.NostroVostroAccount;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.BankRepository;
import com.baghadom.cross_border_payment_simulator.repository.NostroVostroRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Builds the correspondent chain from the nostro accounts themselves: an account
 * owner@correspondent in currency C means "owner can pay correspondent in C".
 * Breadth-first search finds the shortest chain whose last leg settles in the target currency.
 */
@Service
@RequiredArgsConstructor
public class RoutingService {

    private static final int MAX_HOPS = 4;

    private final NostroVostroRepository nostroRepository;
    private final BankRepository bankRepository;

    public record Hop(String from, String to, String currency) {
        @Override
        public String toString() { return from + ">" + to + ":" + currency; }
    }

    public List<Hop> resolve(String senderBic, String receiverBic, String targetCurrency) {
        if (!bankRepository.existsById(senderBic)) {
            throw PaymentException.unprocessable("UNKNOWN_BIC", "Sender bank " + senderBic + " is not on the network");
        }
        if (!bankRepository.existsById(receiverBic)) {
            throw PaymentException.unprocessable("UNKNOWN_BIC", "Receiver bank " + receiverBic + " is not on the network");
        }
        if (senderBic.equals(receiverBic)) {
            throw PaymentException.unprocessable("SAME_BANK", "Sender and receiver bank are the same; use a local transfer");
        }

        Map<String, List<NostroVostroAccount>> edges = nostroRepository.findAll().stream()
                .sorted(Comparator.comparing(NostroVostroAccount::getCorrespondentBic)
                        .thenComparing(NostroVostroAccount::getCurrency))
                .collect(Collectors.groupingBy(NostroVostroAccount::getOwnerBic, LinkedHashMap::new, Collectors.toList()));

        Map<String, Hop> cameFrom = new HashMap<>();
        Map<String, Integer> depth = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(senderBic);
        depth.put(senderBic, 0);

        while (!queue.isEmpty()) {
            String bank = queue.poll();
            int d = depth.get(bank);
            if (d >= MAX_HOPS) continue;

            for (NostroVostroAccount acc : edges.getOrDefault(bank, List.of())) {
                String next = acc.getCorrespondentBic();
                Hop hop = new Hop(bank, next, acc.getCurrency());

                if (next.equals(receiverBic)) {
                    if (!acc.getCurrency().equals(targetCurrency)) continue; // must land in target currency
                    LinkedList<Hop> path = new LinkedList<>();
                    path.addFirst(hop);
                    String back = bank;
                    while (cameFrom.containsKey(back)) {
                        Hop prev = cameFrom.get(back);
                        path.addFirst(prev);
                        back = prev.from();
                    }
                    return path;
                }
                if (depth.containsKey(next)) continue;
                depth.put(next, d + 1);
                cameFrom.put(next, hop);
                queue.add(next);
            }
        }
        throw PaymentException.unprocessable("NO_ROUTE", "No correspondent route from " + senderBic
                + " to " + receiverBic + " that settles in " + targetCurrency);
    }

    public static String encode(List<Hop> hops) {
        return hops.stream().map(Hop::toString).collect(Collectors.joining(","));
    }

    public static List<Hop> decode(String route) {
        List<Hop> hops = new ArrayList<>();
        for (String part : route.split(",")) {
            String[] fromRest = part.split(">");
            String[] toCcy = fromRest[1].split(":");
            hops.add(new Hop(fromRest[0], toCcy[0], toCcy[1]));
        }
        return hops;
    }
}
