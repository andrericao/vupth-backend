package com.ospaulos.vupth.domain.professional.exception;

import java.util.UUID;

public class ProfessionalHasActiveAttendancesException extends RuntimeException {

    /**
     * DEC-290 (Andre, 02/12): a frase do profissional que tenta ficar "Fora" (OFF) com clientes na fila — mesmo tom
     * da de fechar o estabelecimento. O Partner mostra a mesma, numa constante so.
     */
    public static final String GOING_OFF_MESSAGE = "Não é possível ficar indisponível com clientes na fila.";

    public ProfessionalHasActiveAttendancesException(UUID professionalId) {
        super("Professional " + professionalId + " has active attendances and cannot be removed.");
    }

    private ProfessionalHasActiveAttendancesException(String message) {
        super(message);
    }

    /** Ficar "Fora" (OFF) com fila propria: 409 PROFESSIONAL_HAS_ACTIVE_ATTENDANCES com a frase da DEC-290. */
    public static ProfessionalHasActiveAttendancesException goingOff() {
        return new ProfessionalHasActiveAttendancesException(GOING_OFF_MESSAGE);
    }
}
