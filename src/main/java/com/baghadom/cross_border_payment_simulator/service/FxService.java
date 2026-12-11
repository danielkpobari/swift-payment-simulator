package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.FxRate;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.FxRateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Currency;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mid-market rates. All conversions pivot through USD (source -> USD -> target), like the
 * correspondent chain. No randomness at execution time: the customer rate is fixed by a quote.
 */
@Service
@RequiredArgsConstructor
public class FxService {

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final double MAX_SHOCK = 0.01;      // ±1% per tick, as before
    private static final double MEAN_REVERSION = 0.10; // pull 10% of the gap back to the base rate

    private final FxRateRepository repo;

    public BigDecimal rate(String from, String to) {
        if (from.equals(to)) return BigDecimal.ONE;
        return repo.findById(from + "_" + to)
                .map(FxRate::getRate)
                .orElseThrow(() -> PaymentException.unprocessable("UNSUPPORTED_CURRENCY",
                        "No FX rate for " + from + "_" + to));
    }

    /** Mid cross rate via the USD pivot. */
    public BigDecimal crossRate(String from, String to) {
        if (from.equals(to)) return BigDecimal.ONE;
        return rate(from, "USD").multiply(rate("USD", to), MC).setScale(10, RoundingMode.HALF_EVEN);
    }

    /** Converts at mid and rounds to the target currency's minor units. */
    public BigDecimal convertMid(BigDecimal amount, String from, String to) {
        return round(amount.multiply(crossRate(from, to), MC), to);
    }

    public static int minorUnits(String currency) {
        try {
            int digits = Currency.getInstance(currency).getDefaultFractionDigits();
            return digits < 0 ? 2 : digits;
        } catch (IllegalArgumentException e) {
            return 2;
        }
    }

    public static BigDecimal round(BigDecimal amount, String currency) {
        return amount.setScale(minorUnits(currency), RoundingMode.HALF_EVEN);
    }

    /** Random walk with mean reversion so rates drift but don't run away. Called by SimulationJobs. */
    @Transactional
    public void updateRates() {
        repo.findAll().forEach(r -> {
            String[] ccys = r.getCurrencyPair().split("_");
            if (ccys.length == 2 && ccys[0].equals(ccys[1])) return; // USD_USD stays 1
            if (r.getBaseRate() == null) r.setBaseRate(r.getRate());

            double current = r.getRate().doubleValue();
            double shock = ThreadLocalRandom.current().nextDouble(-MAX_SHOCK, MAX_SHOCK);
            double reversion = MEAN_REVERSION * (r.getBaseRate().doubleValue() - current) / current;

            r.setRate(r.getRate()
                    .multiply(BigDecimal.valueOf(1 + shock + reversion), MC)
                    .setScale(10, RoundingMode.HALF_EVEN));
            r.setLastUpdated(LocalDateTime.now());
        });
    }
}
