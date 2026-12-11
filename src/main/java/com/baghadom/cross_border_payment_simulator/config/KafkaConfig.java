package com.baghadom.cross_border_payment_simulator.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka is opt-in: set sim.kafka.enabled=true and point spring.kafka.bootstrap-servers at a broker.
 * Payment status events are then published to sim.kafka.topic as JSON, keyed by txnId.
 */
@Configuration
@ConditionalOnProperty(name = "sim.kafka.enabled", havingValue = "true")
public class KafkaConfig {

    @Bean
    public NewTopic paymentEventsTopic(@Value("${sim.kafka.topic:payment-events}") String topic) {
        return TopicBuilder.name(topic).partitions(3).replicas(1).build();
    }
}
