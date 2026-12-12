package com.ospaulos.vupth.domain.attendance.exception;

import java.time.OffsetDateTime;

/**
 * DEC-302: o horario pedido cruza mais de 10 min com o pedido de outro cliente feito antes, em dia sem agenda. Vence quem
 * pediu primeiro: 409 {@code AGENDA_SLOT_REQUESTED}, e o cliente escolhe outro horario.
 */
public class AgendaSlotRequestedException extends RuntimeException {
    public AgendaSlotRequestedException(OffsetDateTime takenAt) {
        super("Este horário já foi pedido por outro cliente (" + takenAt + "). Escolha outro horário.");
    }
}
