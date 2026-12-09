package com.ospaulos.vupth.domain.attendance.exception;

public class BookingNotCancellableException extends RuntimeException {

    public BookingNotCancellableException() {
        super("Só dá para cancelar aqui um horário marcado por você que ainda não entrou na fila.");
    }
}
