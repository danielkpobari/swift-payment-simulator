package com.baghadom.cross_border_payment_simulator.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** A firm FX quote: the rate is locked until expiresAt and can be used once. */
@Entity
@Table(name = "fx_quote")
@Data
public class FxQuote {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private String sourceCurrency;
    private String targetCurrency;
    private String chargeBearer;

    @Column(precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(precision = 19, scale = 2)
    private BigDecimal fee;
    @Column(precision = 19, scale = 2)
    private BigDecimal debitAmount;
    @Column(precision = 19, scale = 2)
    private BigDecimal principalAmount;
    @Column(precision = 19, scale = 2)
    private BigDecimal convertedAmount;
    @Column(precision = 19, scale = 2)
    private BigDecimal usdEquivalent;

    @Column(precision = 20, scale = 10)
    private BigDecimal midRate;
    @Column(precision = 20, scale = 10)
    private BigDecimal customerRate;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime expiresAt;
    private boolean used;
}
