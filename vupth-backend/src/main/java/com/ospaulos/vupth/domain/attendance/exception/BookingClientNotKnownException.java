package com.ospaulos.vupth.domain.attendance.exception;

public class BookingClientNotKnownException extends RuntimeException {

    public BookingClientNotKnownException() {
        super("Este cliente ainda não foi atendido por você. Agende pelo nome.");
    }
}
