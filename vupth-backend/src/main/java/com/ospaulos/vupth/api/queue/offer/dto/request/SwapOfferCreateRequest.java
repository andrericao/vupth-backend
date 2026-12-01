package com.ospaulos.vupth.api.queue.offer.dto.request;

import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * Cria uma oferta ABERTA de troca de posicao (Client C13).
 *
 * <ul>
 *   <li><b>Na fila</b>: {@code { attendanceId, direction }} — o solicitante ja tem um atendimento
 *       SCHEDULED na fila.</li>
 *   <li><b>Fora da fila</b>: {@code { professionalId, serviceItemIds, direction: EARLIER }} — o
 *       solicitante ainda nao entrou; posicao implicita = fim.</li>
 * </ul>
 *
 * Exatamente um entre {@code attendanceId} e {@code professionalId} deve vir preenchido (validado
 * no service). {@code direction} e sempre obrigatorio.
 *
 * <p>{@code waitMinutes} (pedido-de-fora-da-fila, DEC-289): so de fora da fila — quanto o solicitante espera
 * uma resposta, 30, 60 ou 120 minutos; o pedido morre nesse prazo. Sem ele, o pedido vale ate o fechamento do
 * dia (o app antigo). Dentro da fila e ignorado: la o prazo e a previsao do proprio solicitante (DEC-282).</p>
 */
public record SwapOfferCreateRequest(
        UUID attendanceId,
        UUID professionalId,
        List<UUID> serviceItemIds,
        @NotNull SwapOfferDirection direction,
        Integer waitMinutes
) {
    /** As esperas que quem pede de fora da fila pode escolher (DEC-289). */
    public static final java.util.Set<Integer> WAIT_OPTIONS = java.util.Set.of(30, 60, 120);

    public SwapOfferCreateRequest(UUID attendanceId, UUID professionalId, List<UUID> serviceItemIds,
                                  SwapOfferDirection direction) {
        this(attendanceId, professionalId, serviceItemIds, direction, null);
    }
}
