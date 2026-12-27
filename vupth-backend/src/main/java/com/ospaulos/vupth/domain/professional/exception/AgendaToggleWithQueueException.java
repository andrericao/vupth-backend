package com.ospaulos.vupth.domain.professional.exception;

/** DEC-585: quem trabalha com fila e agenda tem so o toggle da fila ({@code PATCH /professional/me/accepting-new}). */
public class AgendaToggleWithQueueException extends RuntimeException {

    public AgendaToggleWithQueueException() {
        super("Quem trabalha com fila e agenda usa o botão da fila para fechar o dia.");
    }
}
