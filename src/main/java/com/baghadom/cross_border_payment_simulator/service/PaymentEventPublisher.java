package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.CrossBorderTxn;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Payment status events: always to WebSocket /topic/payments (dashboard), and to Kafka when
 * sim.kafka.enabled=true. Sent after commit so listeners never see a state that rolls back.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventPublisher {

    private final SimpMessagingTemplate wsTemplate;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<KafkaTemplate<String, String>> kafkaTemplate;

    @Value("${sim.kafka.enabled:false}")
    private boolean kafkaEnabled;

    @Value("${sim.kafka.topic:payment-events}")
    private String topic;

    public void publish(CrossBorderTxn txn) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("txnId", txn.getId().toString());
        event.put("status", txn.getStatus());
        event.put("statusReason", txn.getStatusReason());
        event.put("senderBic", txn.getSenderBic());
        event.put("receiverBic", txn.getReceiverBic());
        event.put("creditedAmount", txn.getCreditedAmount());
        event.put("targetCurrency", txn.getTargetCurrency());
        event.put("at", LocalDateTime.now().toString());

        Runnable send = () -> {
            try {
                wsTemplate.convertAndSend("/topic/payments", event);
                if (kafkaEnabled) {
                    KafkaTemplate<String, String> kafka = kafkaTemplate.getIfAvailable();
                    if (kafka != null) kafka.send(topic, txn.getId().toString(), objectMapper.writeValueAsString(event));
                }
            } catch (Exception e) {
                log.warn("Could not publish payment event for {}: {}", txn.getId(), e.getMessage());
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
