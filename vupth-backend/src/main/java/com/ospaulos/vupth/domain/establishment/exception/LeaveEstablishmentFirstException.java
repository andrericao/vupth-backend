package com.ospaulos.vupth.domain.establishment.exception;

import java.util.UUID;

/** Quem atende na loja de outra pessoa sai dela antes de criar a sua (DEC-513). Vira {@code 409 LEAVE_ESTABLISHMENT_FIRST}. */
public class LeaveEstablishmentFirstException extends RuntimeException {

    private final UUID currentEstablishmentId;

    public LeaveEstablishmentFirstException(UUID currentEstablishmentId) {
        super("Para criar uma loja, saia antes da loja em que você atende.");
        this.currentEstablishmentId = currentEstablishmentId;
    }

    public UUID getCurrentEstablishmentId() {
        return currentEstablishmentId;
    }
}
