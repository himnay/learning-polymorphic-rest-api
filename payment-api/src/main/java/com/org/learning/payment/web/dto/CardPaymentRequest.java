package com.org.learning.payment.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/**
 * Card payment — discriminator value {@code CARD}. Card-only constraints (cardNumber, cvv)
 * live here, not in a global if-soup: {@code @Valid} checks the subtype that Jackson has chosen.
 *
 * <p>The patterns are anchored with {@code ^} and {@code $} for the API description. Java always
 * compares the whole value, but an OpenAPI pattern without anchors also accepts longer ones.
 */
public record CardPaymentRequest(
        @Pattern(regexp = "^CARD$", message = "must be CARD") String type,
        @NotNull @Positive BigDecimal amount,
        @NotBlank @Pattern(regexp = "^\\d{16}$", message = "must be exactly 16 digits") String cardNumber,
        @NotBlank @Pattern(regexp = "^\\d{3}$", message = "must be exactly 3 digits") String cvv)
        implements PaymentRequest {

    /** Without card number and cvv, so that they can't end up in a log. */
    @Override
    public String toString() {
        return "CardPaymentRequest[type=%s, amount=%s, cardNumber=(hidden), cvv=(hidden)]".formatted(type, amount);
    }
}
