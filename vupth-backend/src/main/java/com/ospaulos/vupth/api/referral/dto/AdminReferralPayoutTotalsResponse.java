package com.ospaulos.vupth.api.referral.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Os totais do "A pagar" (DEC-479): o geral e o de cada pessoa, a soma das linhas de {@code /admin/referrals/payouts}. */
public record AdminReferralPayoutTotalsResponse(
        @JsonProperty("total") BigDecimal total,
        @JsonProperty("credits") long credits,
        @JsonProperty("beneficiaries") List<Beneficiary> beneficiaries) {

    public record Beneficiary(
            @JsonProperty("beneficiary_id") UUID beneficiaryId,
            @JsonProperty("beneficiary_name") String beneficiaryName,
            @JsonProperty("total") BigDecimal total,
            @JsonProperty("credits") long credits) {
    }
}
