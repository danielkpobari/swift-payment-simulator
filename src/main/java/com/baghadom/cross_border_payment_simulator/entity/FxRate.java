package com.baghadom.cross_border_payment_simulator.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "fx_rates")
@Data
public class FxRate {

    @Id
    private String currencyPair;

    // Hibernate's default BigDecimal column is numeric(38,2), which stored NGN_USD 0.00065 as 0.00
    @Column(precision = 20, scale = 10)
    private BigDecimal rate;

    @Column(precision = 20, scale = 10)
    private BigDecimal baseRate;      // anchor for mean reversion of the random walk

    private LocalDateTime lastUpdated = LocalDateTime.now();
}
