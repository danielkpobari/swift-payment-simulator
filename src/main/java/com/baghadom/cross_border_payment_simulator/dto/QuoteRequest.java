package com.baghadom.cross_border_payment_simulator.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class QuoteRequest {

    @NotNull
    @DecimalMin("0.01")
    @Digits(integer = 15, fraction = 2)
    private BigDecimal amount;

    @NotBlank @Pattern(regexp = "^[A-Z]{3}$")
    private String sourceCurrency;

    @NotBlank @Pattern(regexp = "^[A-Z]{3}$")
    private String targetCurrency;

    private String chargeBearer;
}
