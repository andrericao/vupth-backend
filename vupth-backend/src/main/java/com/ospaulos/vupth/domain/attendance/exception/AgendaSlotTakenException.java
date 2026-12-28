package com.ospaulos.vupth.domain.attendance.exception;

public class AgendaSlotTakenException extends RuntimeException {

    public AgendaSlotTakenException() {
        super("Este horário acabou de ser ocupado. Escolha outro.");
    }
}
