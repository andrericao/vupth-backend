package com.ospaulos.vupth.domain.attendance.exception;

import java.time.OffsetDateTime;

/**
 * "O cliente nao compareceu" fora de hora (falta-do-cliente, DEC-83): so o primeiro da fila, e so depois da espera.
 * Vira {@code 409 NO_SHOW_NOT_FIRST} ou {@code 409 NO_SHOW_TOO_EARLY} (esta com {@code available_at}).
 */
public class NoShowException extends RuntimeException {

    private final String code;
    private final OffsetDateTime availableAt;

    private NoShowException(String code, String message, OffsetDateTime availableAt) {
        super(message);
        this.code = code;
        this.availableAt = availableAt;
    }

    public static NoShowException notFirst() {
        return new NoShowException("NO_SHOW_NOT_FIRST",
                "Só o primeiro da fila pode ser marcado como não compareceu.", null);
    }

    public static NoShowException tooEarly(OffsetDateTime availableAt) {
        return new NoShowException("NO_SHOW_TOO_EARLY",
                "Ainda é cedo para marcar que o cliente não compareceu.", availableAt);
    }

    /** DEC-185: o primeiro agendado do dia antes de horario + 10 min — vira {@code 409 LATE_TOO_EARLY} com {@code available_at}. */
    public static NoShowException lateTooEarly(OffsetDateTime availableAt) {
        return new NoShowException("LATE_TOO_EARLY",
                "Primeiro agendado do dia: só é atrasado 10 minutos depois do horário agendado.", availableAt);
    }

    /** chao-duro (15/09, PR #143): o agendado nunca comeca antes do horario marcado. */
    public static NoShowException startBeforeAppointment(OffsetDateTime appointment) {
        return new NoShowException("START_BEFORE_APPOINTMENT",
                "Agendado: antes da hora marcada, só com o código do cliente (ele está na loja).", appointment);
    }

    public String getCode() {
        return code;
    }

    public OffsetDateTime getAvailableAt() {
        return availableAt;
    }
}
