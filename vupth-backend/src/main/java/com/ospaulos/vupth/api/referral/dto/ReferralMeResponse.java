package com.ospaulos.vupth.api.referral.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * O link de quem indica (Partner e Client): o codigo, o link para compartilhar, quantos clientes chegaram por ele, quantos ja
 * concluiram o corte com credito e quanto ha a receber (inclui a parte de quem atendeu). Compartilhe e ganhe (DEC-113/115): o
 * codigo vale para todo papel e {@code campaigns} traz as campanhas de link em que a pessoa entrou, cada uma com o seu link, para
 * escolher qual compartilhar (uma so por indicado, nao acumulam). {@code pending_release} e o que ja foi ganho e espera o Andre liberar.
 */
public record ReferralMeResponse(
        @JsonProperty("code") String code,
        @JsonProperty("link") String link,
        @JsonProperty("referred_clients") long referredClients,
        @JsonProperty("credited_clients") long creditedClients,
        @JsonProperty("to_receive") BigDecimal toReceive,
        @JsonProperty("pending_release") BigDecimal pendingRelease,
        @JsonProperty("campaigns") List<CampaignLink> campaigns,
        // campanhas-passadas-paginadas (14/11): com ?page=/size=, as encerradas vem uma pagina por vez (as no ar, sempre todas);
        // sem os parametros, nulo e a lista inteira, como antes
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        @JsonProperty("past") PastPage past
) {
    public ReferralMeResponse(String code, String link, long referredClients, long creditedClients, BigDecimal toReceive,
                              BigDecimal pendingRelease, List<CampaignLink> campaigns) {
        this(code, link, referredClients, creditedClients, toReceive, pendingRelease, campaigns, null);
    }

    /** A pagina das campanhas encerradas (as mais recentes primeiro): {@code total} conta so as encerradas. */
    public record PastPage(
            @JsonProperty("page") int page,
            @JsonProperty("size") int size,
            @JsonProperty("total") long total,
            @JsonProperty("total_pages") int totalPages,
            @JsonProperty("has_next") boolean hasNext) {
    }

    /**
     * O link de uma campanha em que a pessoa entrou, com o que ela ja rendeu (dinheiro-por-campanha): {@code to_receive} liberado e
     * ainda nao pago, {@code pending_release} esperando o Andre liberar, {@code received} ja pago. As encerradas continuam na lista
     * com {@code running=false} (o link delas nao rende mais).
     */
    public record CampaignLink(
            @JsonProperty("campaign_id") UUID campaignId,
            @JsonProperty("name") String name,
            @JsonProperty("link") String link,
            @JsonProperty("ends_at") java.time.OffsetDateTime endsAt,
            @JsonProperty("referred_clients") long referredClients,
            @JsonProperty("credited_clients") long creditedClients,
            @JsonProperty("running") boolean running,
            @JsonProperty("to_receive") BigDecimal toReceive,
            @JsonProperty("pending_release") BigDecimal pendingRelease,
            @JsonProperty("received") BigDecimal received) {
    }
}
