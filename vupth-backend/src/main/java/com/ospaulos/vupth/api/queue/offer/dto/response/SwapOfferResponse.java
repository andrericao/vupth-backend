package com.ospaulos.vupth.api.queue.offer.dto.response;

import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.model.SwapOffer;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Representacao de uma oferta aberta de troca de posicao (Client C13), consumida pelo front-client.
 *
 * <p>{@code offeredTime} (pedido-de-troca-traz-horario, André 08/11): o horario previsto de atendimento
 * que QUEM ACEITA passa a ter. Pedido de dentro da fila: a previsao atual do solicitante (a vaga dele).
 * Pedido de fora da fila: o fim da fila (quem aceita cede a vaga e vai para o fim). Previsao, nao
 * promessa: a fila anda. {@code null} quando a oferta nao esta mais aberta ou nao ha como estimar.</p>
 *
 * <p>{@code expiresAt} (DEC-289): ate quando o pedido de fora da fila vale (a espera escolhida); nulo no
 * pedido de dentro da fila e no de fora sem espera.</p>
 */
public record SwapOfferResponse(
        UUID id,
        SwapOfferStatus status,
        SwapOfferDirection direction,
        UUID requesterClientId,
        UUID requesterAttendanceId,
        UUID professionalId,
        UUID establishmentId,
        List<UUID> serviceItemIds,
        UUID resultingAttendanceId,
        OffsetDateTime createdAt,
        OffsetDateTime respondedAt,
        OffsetDateTime offeredTime,
        OffsetDateTime expiresAt,
        boolean mine,
        Integer arrivalNoticeMinutes,
        // fuso-da-loja (DEC-519): o fuso da loja, pelo nome (ex.: America/Manaus)
        @com.fasterxml.jackson.annotation.JsonProperty("time_zone") String timeZone
) {
    /** Sem fila em maos: dentro da fila, a previsao do solicitante; de fora, sem horario. */
    public static SwapOfferResponse from(SwapOffer o) {
        OffsetDateTime offered = o.getStatus() == com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus.OPEN
                && o.getRequesterAttendance() != null
                ? o.getRequesterAttendance().getScheduledTime() : null;
        return from(o, offered);
    }

    public static SwapOfferResponse from(SwapOffer o, OffsetDateTime offeredTime) {
        return from(o, offeredTime, true, null);
    }

    /** {@code mine=false}: a visao de quem recebe, sem os ids de quem pediu (DEC-294). */
    public static SwapOfferResponse from(SwapOffer o, OffsetDateTime offeredTime, boolean mine,
                                         Integer arrivalNoticeMinutes) {
        return new SwapOfferResponse(
                o.getId(),
                o.getStatus(),
                o.getDirection(),
                mine && o.getRequesterClient() != null ? o.getRequesterClient().getId() : null,
                mine && o.getRequesterAttendance() != null ? o.getRequesterAttendance().getId() : null,
                o.getProfessional() != null ? o.getProfessional().getId() : null,
                o.getEstablishment() != null ? o.getEstablishment().getId() : null,
                o.getServiceItems() == null ? List.of()
                        : o.getServiceItems().stream().map(ServiceItem::getId).toList(),
                o.getResultingAttendance() != null ? o.getResultingAttendance().getId() : null,
                o.getCreatedAt(),
                o.getRespondedAt(),
                offeredTime,
                o.getExpiresAt(),
                mine,
                mine ? null : arrivalNoticeMinutes,
                o.getEstablishment() != null ? o.getEstablishment().getTimeZone() : null
        );
    }
}
