package com.ospaulos.vupth.domain.attendance.exception;

public class BookingClientNameRequiredException extends RuntimeException {

    public BookingClientNameRequiredException() {
        super("Informe o nome do cliente.");
    }
}
