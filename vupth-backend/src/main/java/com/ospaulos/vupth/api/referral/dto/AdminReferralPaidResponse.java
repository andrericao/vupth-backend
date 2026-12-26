package com.ospaulos.vupth.api.referral.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/** Quantos creditos foram marcados como pagos, quando, e {@code amount}: o valor registrado (DEC-479). */
public record AdminReferralPaidResponse(
        @JsonProperty("paid_credits") int paidCredits,
        @JsonProperty("paid_at") OffsetDateTime paidAt,
        @JsonProperty("amount") java.math.BigDecimal amount
) {
}
