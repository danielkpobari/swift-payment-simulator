package com.baghadom.cross_border_payment_simulator.service;

import com.baghadom.cross_border_payment_simulator.entity.FxQuote;
import com.baghadom.cross_border_payment_simulator.exception.PaymentException;
import com.baghadom.cross_border_payment_simulator.repository.FxQuoteRepository;
import com.baghadom.cross_border_payment_simulator.util.ChargeBearer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.UUID;

/** Firm quotes: the rate the customer sees is the rate they get, for ttl seconds, once. */
@Service
@RequiredArgsConstructor
public class QuoteService {

    private final FxService fxService;
    private final FeeService feeService;
    private final FxQuoteRepository repo;

    @Value("${sim.fx.spread:0.005}")
    private BigDecimal spread;

    @Value("${sim.fx.quote-ttl-seconds:30}")
    private long ttlSeconds;

    @Transactional
    public FxQuote create(String source, String target, BigDecimal amount, String chargeBearerRaw) {
        String chargeBearer = ChargeBearer.normalize(chargeBearerRaw);
        BigDecimal mid = fxService.crossRate(source, target);
        BigDecimal customerRate = source.equals(target)
                ? BigDecimal.ONE
                : mid.multiply(BigDecimal.ONE.subtract(spread), MathContext.DECIMAL64)
                     .setScale(10, RoundingMode.HALF_EVEN);

        BigDecimal fee = feeService.senderFee(amount, source, chargeBearer);
        boolean ben = "BEN".equals(chargeBearer);
        BigDecimal principal = ben ? amount.subtract(fee) : amount;
        BigDecimal debit = ben ? amount : amount.add(fee);
        if (principal.signum() <= 0) {
            throw PaymentException.unprocessable("AMOUNT_TOO_SMALL",
                    "Amount " + amount + " " + source + " does not cover the fee of " + fee);
        }

        FxQuote q = new FxQuote();
        q.setSourceCurrency(source);
        q.setTargetCurrency(target);
        q.setChargeBearer(chargeBearer);
        q.setAmount(amount);
        q.setFee(fee);
        q.setDebitAmount(debit);
        q.setPrincipalAmount(principal);
        q.setMidRate(mid);
        q.setCustomerRate(customerRate);
        q.setConvertedAmount(FxService.round(principal.multiply(customerRate, MathContext.DECIMAL64), target));
        q.setUsdEquivalent(fxService.convertMid(amount, source, "USD"));
        q.setExpiresAt(LocalDateTime.now().plusSeconds(ttlSeconds));
        return repo.save(q);
    }

    /** Locks and marks a quote used; rejects expired, reused or mismatched quotes. */
    @Transactional
    public FxQuote consume(UUID quoteId, String source, String target, BigDecimal amount, String chargeBearer) {
        FxQuote q = repo.findForUpdate(quoteId)
                .orElseThrow(() -> PaymentException.notFound("QUOTE_NOT_FOUND", "Unknown quote " + quoteId));
        if (q.isUsed()) {
            throw PaymentException.conflict("QUOTE_USED", "Quote " + quoteId + " has already been used");
        }
        if (LocalDateTime.now().isAfter(q.getExpiresAt())) {
            throw PaymentException.conflict("QUOTE_EXPIRED", "Quote " + quoteId + " expired at " + q.getExpiresAt());
        }
        if (!q.getSourceCurrency().equals(source) || !q.getTargetCurrency().equals(target)
                || q.getAmount().compareTo(amount) != 0 || !q.getChargeBearer().equals(chargeBearer)) {
            throw PaymentException.unprocessable("QUOTE_MISMATCH",
                    "Payment currencies, amount or charge bearer do not match quote " + quoteId);
        }
        q.setUsed(true);
        return repo.save(q);
    }

    /** No quote supplied: price at the current rate and consume immediately. */
    @Transactional
    public FxQuote createAndConsume(String source, String target, BigDecimal amount, String chargeBearer) {
        FxQuote q = create(source, target, amount, chargeBearer);
        q.setUsed(true);
        return repo.save(q);
    }
}
