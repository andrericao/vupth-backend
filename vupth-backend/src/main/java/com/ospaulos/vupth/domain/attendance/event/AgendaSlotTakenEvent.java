package com.ospaulos.vupth.domain.attendance.event;

import com.ospaulos.vupth.domain.queue.service.HandsOn;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Um agendamento ocupou este horario do profissional (DEC-515). Ouvido na mesma transacao: as solicitacoes pendentes de outras
 * pessoas para o mesmo horario se ajustam (ate 10 min) ou se encerram. {@code clientId} nulo = o profissional marcou alguem sem conta.
 */
public record AgendaSlotTakenEvent(UUID professionalId, UUID clientId, OffsetDateTime start, HandsOn handsOn) {
}
