package com.ospaulos.vupth.api.establishment.dto.request;

import jakarta.validation.constraints.NotNull;

import java.time.LocalTime;

/** O horario de hoje da loja, definido pelo dono (DEC-487). Fechamento antes da abertura = vira a meia-noite. */
public record OpenStoreTodayRequest(
        @NotNull(message = "opens is required") LocalTime opens,
        @NotNull(message = "closes is required") LocalTime closes) {}
