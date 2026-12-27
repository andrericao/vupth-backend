package com.ospaulos.vupth.api.establishment.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.api.professional.dto.response.OpenTodayResponse.Hours;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.shared.BusinessClock;

import java.time.LocalDate;

/**
 * O dia de hoje da loja, para o dono (DEC-487). {@code open_status} CLOSED depois de abrir o dia = ainda nao ha profissional
 * trabalhando. {@code last_hours}: o horario do "Repetir"; null = nao ha.
 */
public record OpenStoreTodayResponse(
        LocalDate date,
        @JsonProperty("closed_today") boolean closedToday,
        Hours hours,
        @JsonProperty("open_status") OpenStatus openStatus,
        @JsonProperty("last_hours") Hours lastHours) {

    public static OpenStoreTodayResponse from(Establishment store) {
        LocalDate today = BusinessClock.today(store.zone());
        DayHours day = store.getBusinessHours().on(today);
        boolean closed = day != null && day.closed();
        return new OpenStoreTodayResponse(today, closed, closed ? null : Hours.of(day), store.getOpenStatus(),
                Hours.of(store.getBusinessHours().lastOpenDay(today)));
    }
}
