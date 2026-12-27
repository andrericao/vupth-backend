package com.ospaulos.vupth.api.professional.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.LocalTime;

/** Abrir hoje num dia fechado (DEC-473/476): funcionamento e refeicoes so de hoje; sem {@code lunch} ou {@code dinner}, sem a refeicao. */
public record OpenTodayRequest(
        @NotNull(message = "opens is required") LocalTime opens,
        @NotNull(message = "closes is required") LocalTime closes,
        @Valid Meal lunch,
        @Valid Meal dinner) {

    public record Meal(
            @NotNull(message = "start is required") LocalTime start,
            @NotNull(message = "end is required") LocalTime end) {}
}
