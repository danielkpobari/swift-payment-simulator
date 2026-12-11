package com.baghadom.cross_border_payment_simulator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Clock of the simulation. Each job calls a transactional service, one payment per transaction. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "sim.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SimulationJobs {

    private final SettlementService settlementService;
    private final LiquidityService liquidityService;
    private final FxService fxService;

    @Scheduled(fixedDelay = 1000)
    public void settleDuePayments() {
        for (UUID id : settlementService.dueIds()) {
            try {
                settlementService.settle(id);
            } catch (Exception e) {
                log.warn("Settlement of {} failed, will retry: {}", id, e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelay = 10000)
    public void treasuryTopUps() {
        liquidityService.topUpNostros();
    }

    @Scheduled(fixedRate = 5000)
    public void driftRates() {
        fxService.updateRates();
    }
}
