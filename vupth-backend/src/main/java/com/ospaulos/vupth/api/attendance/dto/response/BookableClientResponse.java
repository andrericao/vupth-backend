package com.ospaulos.vupth.api.attendance.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/** Sugestao de nome no agendamento pelo profissional: so clientes que ele mesmo ja atendeu ou agendou. */
public record BookableClientResponse(
        @JsonProperty("client_id") UUID clientId,
        @JsonProperty("client_name") String clientName,
        @JsonProperty("client_phone") String clientPhone
) {
}
