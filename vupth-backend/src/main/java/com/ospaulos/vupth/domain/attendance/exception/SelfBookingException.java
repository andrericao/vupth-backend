package com.ospaulos.vupth.domain.attendance.exception;

import java.util.UUID;

/**
 * sem-agendar-consigo-mesmo (André, 01/12): o profissional, entrando como cliente, não marca com ele mesmo
 * (fila, intenção, pedido de corte nem encaixe). O cliente e o profissional são a mesma pessoa quando os ids
 * coincidem (os dois vêm do {@code BaseUser} por {@code @MapsId}; o e-mail é único). Marcar com outro
 * profissional, até da própria loja, continua permitido.
 *
 * Mapeada para HTTP 422 com code SELF_BOOKING_NOT_ALLOWED.
 */
public class SelfBookingException extends RuntimeException {

    public SelfBookingException() {
        super("Você não pode marcar um horário com você mesmo. Escolha outro profissional.");
    }

    /** Recusa quando quem marca é o próprio profissional escolhido. Ids nulos (convidado) passam. */
    public static void rejectIfSame(UUID clientId, UUID professionalId) {
        if (clientId != null && clientId.equals(professionalId)) {
            throw new SelfBookingException();
        }
    }
}
