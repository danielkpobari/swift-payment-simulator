package com.baghadom.cross_border_payment_simulator.dto;

import com.baghadom.cross_border_payment_simulator.entity.SwiftMessage;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@Builder
public class CrossBorderResponse {
    private UUID txnId;
    private String uetr;
    private String status;
    private String statusReason;
    private String chargeBearer;
    private BigDecimal debitAmount;         // source currency, taken from the customer
    private BigDecimal fee;                 // source currency
    private BigDecimal fxRate;              // customer rate
    private BigDecimal convertedAmount;     // target currency, before intermediary charges
    private BigDecimal intermediaryCharges; // target currency
    private BigDecimal creditedAmount;      // target currency, what the beneficiary receives
    private LocalDate valueDate;
    private List<String> route;
    private UUID quoteId;
    private boolean replayed;               // true when served from the idempotency key
    private String isoMessage;
    private List<SwiftMessage> swiftHops;
}
