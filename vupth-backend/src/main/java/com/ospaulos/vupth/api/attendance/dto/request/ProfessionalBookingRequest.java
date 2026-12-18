package com.ospaulos.vupth.api.attendance.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * agenda-pelo-profissional (DEC-299): o profissional agenda um cliente. Ou {@code client_id} (cliente com app que ele ja atendeu,
 * vindo da sugestao) ou {@code client_name}. {@code confirm_conflict} = o profissional leu o aviso e decidiu marcar assim mesmo.
 */
public record ProfessionalBookingRequest(
        @JsonProperty("client_id") UUID clientId,
        @JsonProperty("client_name") @Size(max = 60) String clientName,
        @JsonProperty("client_phone") @Size(max = 20) String clientPhone,
        @NotEmpty List<UUID> serviceItemIds,
        @NotNull OffsetDateTime desiredTime,
        @JsonProperty("confirm_conflict") boolean confirmConflict,
        // DEC-313: a tolerancia do agendado em minutos (0 a 180); nula = o padrao, 30
        @JsonProperty("tolerance_minutes") @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(180)
        Integer toleranceMinutes
) {
}
