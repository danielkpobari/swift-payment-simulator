package com.baghadom.cross_border_payment_simulator.util;

import com.baghadom.cross_border_payment_simulator.exception.PaymentException;

/** Accepts MT-style (OUR/SHA/BEN) or ISO 20022 (DEBT/SHAR/CRED) codes; stores MT-style. */
public final class ChargeBearer {

    private ChargeBearer() {}

    public static String normalize(String value) {
        if (value == null || value.isBlank()) return "SHA";
        return switch (value.trim().toUpperCase()) {
            case "OUR", "DEBT" -> "OUR";
            case "SHA", "SHAR" -> "SHA";
            case "BEN", "CRED" -> "BEN";
            default -> throw PaymentException.badRequest("INVALID_CHARGE_BEARER",
                    "chargeBearer must be OUR, SHA or BEN");
        };
    }

    /** ISO 20022 ChrgBr code. "SHA" is not a valid ISO value; "SHAR" is. */
    public static String toIso(String chargeBearer) {
        return switch (chargeBearer) {
            case "OUR" -> "DEBT";
            case "BEN" -> "CRED";
            default -> "SHAR";
        };
    }
}
