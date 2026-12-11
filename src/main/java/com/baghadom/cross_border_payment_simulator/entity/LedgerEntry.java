package com.baghadom.cross_border_payment_simulator.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Double-entry ledger line. Every journal balances per currency (sum DR == sum CR).
 * Account names: CUSTOMER:{name}@{bic}, FEE_INCOME:{bic}, FX_POSITION:{bic},
 * NOSTRO:{owner}@{correspondent}, VOSTRO:{owner}@{correspondent}, SUSPENSE:{bic}, LIQUIDITY_POOL:{ccy}
 */
@Entity
@Table(name = "ledger_entry")
@Data
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private UUID journalId;
    private UUID txnId;            // null for treasury movements
    private String account;
    private String direction;      // DR | CR
    @Column(precision = 21, scale = 2)
    private BigDecimal amount;
    private String currency;
    private String narrative;
    private LocalDateTime createdAt = LocalDateTime.now();
}
