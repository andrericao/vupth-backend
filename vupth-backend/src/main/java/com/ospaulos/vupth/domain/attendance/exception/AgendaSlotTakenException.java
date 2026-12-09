package com.ospaulos.vupth.domain.attendance.exception;

public class AgendaSlotTakenException extends RuntimeException {

    public AgendaSlotTakenException() {
        super("Este horário já está ocupado. Escolha outro.");
    }
}
