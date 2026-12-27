package com.ospaulos.vupth.domain.professional.exception;

import com.ospaulos.vupth.domain.professional.model.Professional;

/** O profissional desligou "Agenda liberada" neste dia (DEC-583): agendar direto e recusado; o cliente solicita. */
public class AgendaNotAcceptingNewException extends RuntimeException {

    public AgendaNotAcceptingNewException() {
        super("O profissional fechou a agenda deste dia para novos agendamentos. Solicite um horário.");
    }

    public static void rejectIfClosed(Professional professional, java.time.LocalDate date) {
        if (professional.hasClosedAgendaOn(date)) {
            throw new AgendaNotAcceptingNewException();
        }
    }
}
