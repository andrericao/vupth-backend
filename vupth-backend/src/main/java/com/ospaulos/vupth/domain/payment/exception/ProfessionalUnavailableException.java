package com.ospaulos.vupth.domain.payment.exception;

import java.util.UUID;

/** DEC-273: profissional sem CPF depois do prazo nao recebe cliente — 409 PROFESSIONAL_UNAVAILABLE. */
public class ProfessionalUnavailableException extends RuntimeException {

    public ProfessionalUnavailableException(UUID professionalId) {
        super("This professional is not available: " + professionalId);
    }
}
