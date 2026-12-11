package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.CrossBorderTxn;
import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unwinds a payment that has (partly) moved: gives back every nostro debit and mirrors every
 * ledger entry, so balances and the ledger return to where they were before the payment.
 */
@Service
@RequiredArgsConstructor
public class ReversalService {

    private final LedgerService ledgerService;
    private final NostroVostroService nostroService;
    private final SwiftNetworkService swiftNetworkService;

    @Transactional
    public void reverse(CrossBorderTxn txn, String narrative) {
        for (SwiftMessage msg : swiftNetworkService.getMessagesForTxn(txn.getId())) {
            if ("pacs.008".equals(msg.getMessageType()) && "SENT".equals(msg.getStatus())) {
                nostroService.credit(msg.getSenderBic(), msg.getReceiverBic(), msg.getCurrency(), msg.getAmount());
                msg.setStatus("RETURNED");
                swiftNetworkService.save(msg);
            }
        }
        ledgerService.reverse(txn.getId(), narrative);
    }
}
