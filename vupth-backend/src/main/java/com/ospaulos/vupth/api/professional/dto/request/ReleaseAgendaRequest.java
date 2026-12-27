package com.ospaulos.vupth.api.professional.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

/** O toggle "Agenda liberada" de hoje (DEC-583). */
public record ReleaseAgendaRequest(
        @NotNull(message = "agenda_released is required") @JsonProperty("agenda_released") Boolean agendaReleased) {}
