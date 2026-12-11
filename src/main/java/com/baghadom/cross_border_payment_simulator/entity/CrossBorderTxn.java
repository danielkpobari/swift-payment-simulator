package com.baghadom.cross_border_payment_simulator.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One customer payment. Status flow (plain strings on purpose):
 *   ON_HOLD (compliance review) -> PENDING (accepted, in flight) -> SETTLED
 *   any non-final state -> REJECTED | CANCELLED (recalled)
 */
@Entity
@Table(name = "cross_border_txn")
@Data
public class CrossBorderTxn {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;                 // also used as the gpi UETR

    @Version
    private Long version;            // guards concurrent state changes (settle vs recall)

    @Column(unique = true, length = 64)
    private String idempotencyKey;

    private UUID quoteId;

    private String sourceCurrency;
    private String targetCurrency;

    @Column(precision = 19, scale = 2)
    private BigDecimal amount;               // instructed amount, source currency
    @Column(precision = 19, scale = 2)
    private BigDecimal fee;                  // sender bank fee, source currency
    @Column(precision = 19, scale = 2)
    private BigDecimal debitAmount;          // total taken from the customer, source currency
    @Column(precision = 19, scale = 2)
    private BigDecimal principalAmount;      // amount that is converted and sent, source currency
    @Column(precision = 19, scale = 2)
    private BigDecimal usdEquivalent;        // used for AML screening

    @Column(precision = 20, scale = 10)
    private BigDecimal fxRate;               // customer rate (mid minus spread), source -> target
    @Column(precision = 20, scale = 10)
    private BigDecimal midRate;

    @Column(precision = 19, scale = 2)
    private BigDecimal convertedAmount;      // principal * fxRate, target currency (gross)
    @Column(precision = 19, scale = 2)
    private BigDecimal agentCharge;          // per intermediary agent, target currency (SHA/BEN only)
    @Column(precision = 19, scale = 2)
    private BigDecimal intermediaryCharges;  // total deducted en route, target currency
    @Column(precision = 19, scale = 2)
    private BigDecimal creditedAmount;       // what the beneficiary receives, target currency

    private String chargeBearer;             // OUR | SHA | BEN
    private String status;
    @Column(length = 500)
    private String statusReason;

    private String sender;
    private String receiver;
    private String senderBic;
    private String receiverBic;
    private String debtorAccount;
    private String creditorAccount;
    private String purposeCode;
    @Column(length = 140)
    private String remittanceInfo;

    @Column(length = 500)
    private String route;                    // e.g. GTBINGLA>CITIUS33:USD,CITIUS33>DEUTDEDB:EUR
    private String endToEndId;
    private LocalDate valueDate;

    @Column(columnDefinition = "TEXT")
    private String isoMessage;               // first-hop pacs.008

    @Column(updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt;
    private LocalDateTime settleAfter;
    private LocalDateTime settledAt;

    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
