package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import com.baghadom.cross_border_payment_simulator.repository.SwiftMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The simulated network: records every message exchanged between banks, in order. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SwiftNetworkService {

    private final SwiftMessageRepository repo;

    @Transactional
    public SwiftMessage record(UUID txnId, String type, String msgRef, String txRef, String from, String to,
                               BigDecimal amount, String currency, String status, String reasonCode, String xml) {
        SwiftMessage msg = new SwiftMessage();
        msg.setTxnId(txnId);
        msg.setSeq((int) repo.countByTxnId(txnId) + 1);
        msg.setMessageType(type);
        msg.setMsgRef(msgRef);
        msg.setTxRef(txRef);
        msg.setSenderBic(from);
        msg.setReceiverBic(to);
        msg.setAmount(amount);
        msg.setCurrency(currency);
        msg.setStatus(status);
        msg.setReasonCode(reasonCode);
        msg.setIsoXml(xml);
        log.info("SWIFT {} {} -> {} | {} {} | {}{}", type, from, to, amount, currency, status,
                reasonCode != null ? " " + reasonCode : "");
        return repo.save(msg);
    }

    @Transactional
    public SwiftMessage save(SwiftMessage msg) {
        return repo.save(msg);
    }

    public List<SwiftMessage> getMessagesForTxn(UUID txnId) {
        return repo.findByTxnIdOrderBySeqAsc(txnId);
    }
}
