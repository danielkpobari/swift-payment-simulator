package com.baghadom.cross_border_payment_simulator.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * Sender bank fee = percentage of the amount + a flat USD fee converted to the source currency.
 * OUR adds a surcharge because the sender pre-pays the intermediaries (they then deduct nothing).
 * SHA/BEN: each intermediary agent deducts its own charge from the amount in flight.
 */
@Service
@RequiredArgsConstructor
public class FeeService {

    private final FxService fxService;

    @Value("${sim.fees.percentage:0.015}")
    private BigDecimal percentage;

    @Value("${sim.fees.flat-usd:2}")
    private BigDecimal flatUsd;

    @Value("${sim.fees.our-surcharge-usd:15}")
    private BigDecimal ourSurchargeUsd;

    @Value("${sim.fees.intermediary-usd:10}")
    private BigDecimal intermediaryUsd;

    /** Fee in the source currency. */
    public BigDecimal senderFee(BigDecimal amount, String sourceCurrency, String chargeBearer) {
        BigDecimal flat = "OUR".equals(chargeBearer) ? flatUsd.add(ourSurchargeUsd) : flatUsd;
        BigDecimal fee = amount.multiply(percentage).add(fxService.convertMid(flat, "USD", sourceCurrency));
        return FxService.round(fee, sourceCurrency);
    }

    /** Charge each intermediary agent takes, in the target currency. */
    public BigDecimal intermediaryCharge(String chargeBearer, String targetCurrency) {
        if ("OUR".equals(chargeBearer)) return BigDecimal.ZERO;
        return fxService.convertMid(intermediaryUsd, "USD", targetCurrency);
    }
}
