package com.baghadom.cross_border_payment_simulator.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** All background jobs (rates, settlement, treasury, arbitrage). Tests switch this off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "sim.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
