package com.baghadom.cross_border_payment_simulator.util;

import java.math.BigInteger;

public final class Iban {

    private Iban() {}

    /** ISO 13616 check: country code, check digits, mod-97 == 1. */
    public static boolean isValid(String raw) {
        if (raw == null) return false;
        String iban = raw.replace(" ", "").toUpperCase();
        if (!iban.matches("^[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}$")) return false;
        String rearranged = iban.substring(4) + iban.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (char c : rearranged.toCharArray()) {
            digits.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
        }
        return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    public static String normalize(String raw) {
        return raw == null ? null : raw.replace(" ", "").toUpperCase();
    }
}
