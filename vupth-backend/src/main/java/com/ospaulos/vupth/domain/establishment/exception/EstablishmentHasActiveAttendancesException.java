package com.ospaulos.vupth.domain.establishment.exception;

import java.util.UUID;

/**
 * Lançada quando um establishment tenta fechar (open-status = CLOSED ou TEMPORARILY_CLOSED)
 * enquanto ainda há atendimento ativo ou fila de espera — o dono não pode "sumir" com a loja
 * deixando clientes na fila ou em atendimento (Partner BUG6).
 *
 * Ativo = atendimento em {@code SCHEDULED}, {@code LATE}, {@code IN_PROGRESS} ou {@code PAUSED}.
 * Mapeada para HTTP 409 com code ESTABLISHMENT_HAS_ACTIVE_ATTENDANCES.
 *
 * <p>mensagem-fechar-loja-com-fila (01/12): a mensagem e a que o app mostra ao dono.</p>
 */
public class EstablishmentHasActiveAttendancesException extends RuntimeException {
    public static final String MESSAGE = "Não é possível fechar o estabelecimento com clientes na fila.";

    private final UUID establishmentId;

    public EstablishmentHasActiveAttendancesException(UUID id) {
        super(MESSAGE);
        this.establishmentId = id;
    }

    public UUID getEstablishmentId() {
        return establishmentId;
    }
}
