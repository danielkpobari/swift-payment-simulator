package com.baghadom.cross_border_payment_simulator.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;
import java.util.UUID;

@Data
public class CrossBorderRequest {

    /** 8 or 11 character BIC: bank(4) country(2) location(2) [branch(3)]. */
    public static final String BIC_REGEX = "^[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?$";

    @NotBlank @Size(max = 140)
    private String sender;

    @NotBlank @Size(max = 140)
    private String receiver;

    @NotNull
    @DecimalMin(value = "0.01", message = "must be at least 0.01")
    @Digits(integer = 15, fraction = 2)
    private BigDecimal amount;

    @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "must be an ISO 4217 code, e.g. NGN")
    private String sourceCurrency;

    @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "must be an ISO 4217 code, e.g. GBP")
    private String targetCurrency;

    @NotBlank @Pattern(regexp = BIC_REGEX, message = "must be an 8 or 11 character BIC")
    private String senderBic;   // e.g. GTBINGLA

    @NotBlank @Pattern(regexp = BIC_REGEX, message = "must be an 8 or 11 character BIC")
    private String receiverBic; // e.g. BARCGB22

    /** OUR | SHA | BEN (or DEBT | SHAR | CRED). Defaults to SHA. */
    private String chargeBearer;

    /** Optional firm quote from POST /api/fx/quote. Without it the current rate is used. */
    private UUID quoteId;

    @Size(max = 34)
    private String debtorAccount;

    @Size(max = 34)
    private String creditorAccount;   // IBAN for EUR/GBP beneficiaries, otherwise free format

    @Pattern(regexp = "^[A-Z]{4}$", message = "must be a 4 letter ISO purpose code, e.g. SALA")
    private String purposeCode;

    @Size(max = 140)
    private String remittanceInfo;
}
