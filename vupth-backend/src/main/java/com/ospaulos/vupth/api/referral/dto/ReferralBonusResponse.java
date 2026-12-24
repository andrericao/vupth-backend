package com.ospaulos.vupth.api.referral.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * totais-de-dinheiro-prontos (DEC-479): a Bonificacao de quem chama (profissional ou dono), ja somada; o app so mostra. Premio de teste
 * nao e dinheiro e fica fora. O que esta em aberto e o de hoje e nao segue o periodo; o recebido segue, pelo dia do pagamento em
 * Brasilia. {@code open} = {@code pending_release} (espera a liberacao) + {@code to_receive} (liberado), como em {@code /referrals/me}.
 * {@code total} = {@code open} + {@code received_in_period}.
 */
public record ReferralBonusResponse(
        @JsonProperty("date_from") LocalDate dateFrom,
        @JsonProperty("date_to") LocalDate dateTo,
        @JsonProperty("total") BigDecimal total,
        @JsonProperty("open") BigDecimal open,
        @JsonProperty("pending_release") BigDecimal pendingRelease,
        @JsonProperty("to_receive") BigDecimal toReceive,
        @JsonProperty("received_in_period") BigDecimal receivedInPeriod,
        @JsonProperty("campaigns") List<CampaignBonus> campaigns) {

    /** {@code received}: tudo o que ela ja pagou; {@code payments}: por dia, do mais novo ao mais antigo, e soma {@code received}. */
    public record CampaignBonus(
            @JsonProperty("campaign_id") UUID campaignId,
            @JsonProperty("name") String name,
            @JsonProperty("starts_at") OffsetDateTime startsAt,
            @JsonProperty("ends_at") OffsetDateTime endsAt,
            @JsonProperty("open") BigDecimal open,
            @JsonProperty("pending_release") BigDecimal pendingRelease,
            @JsonProperty("pending_release_count") long pendingReleaseCount,
            @JsonProperty("to_receive") BigDecimal toReceive,
            // a proxima quarta de pagamento (DEC-404) do que ja foi liberado; nula sem nada liberado ou se ja passou
            @JsonProperty("expected_on") LocalDate expectedOn,
            @JsonProperty("received_in_period") BigDecimal receivedInPeriod,
            @JsonProperty("received") BigDecimal received,
            // de sempre, sem periodo: open + received
            @JsonProperty("total_all_time") BigDecimal totalAllTime,
            @JsonProperty("payments") List<DayPayment> payments) {
    }

    public record DayPayment(@JsonProperty("day") LocalDate day, @JsonProperty("amount") BigDecimal amount) {
    }
}
