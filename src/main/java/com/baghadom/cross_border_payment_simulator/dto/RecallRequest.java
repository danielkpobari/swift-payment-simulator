package com.baghadom.cross_border_payment_simulator.dto;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class RecallRequest {

    /** camt.056 cancellation reason: DUPL duplicate, CUST customer request, FRAD fraud, TECH technical, UPAY undue payment. */
    @Pattern(regexp = "^(DUPL|CUST|FRAD|TECH|UPAY)$", message = "must be DUPL, CUST, FRAD, TECH or UPAY")
    private String reason = "CUST";
}
