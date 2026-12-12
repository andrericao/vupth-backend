package com.ospaulos.vupth.domain.attendance.exception;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

/** O horario do profissional esbarra em algo; ele ve o aviso e decide ({@code confirm_conflict}). */
public class AgendaConflictException extends RuntimeException {

    public enum Type { APPOINTMENT, BREAK, OUTSIDE_HOURS }

    /** {@code start}, duracao e nome so no APPOINTMENT. */
    public record Conflict(Type type, OffsetDateTime start,
                           @JsonProperty("duration_minutes") Integer durationMinutes,
                           @JsonProperty("client_name") String clientName) {
    }

    private final transient List<Conflict> conflicts;

    public AgendaConflictException(List<Conflict> conflicts) {
        super("Este horário tem conflito na sua agenda.");
        this.conflicts = conflicts;
    }

    public List<Conflict> getConflicts() {
        return conflicts;
    }
}
