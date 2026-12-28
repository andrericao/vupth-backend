package com.ospaulos.vupth.api.professional.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.professional.valueObject.OperationMode;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * O dia de hoje para "Abrir hoje" (DEC-473/476). {@code closed_today}: hoje e dia fechado (na semana dele ou na da loja) e abrir
 * pede o horario. {@code last_*}: o ultimo horario e as ultimas refeicoes guardados, para o app oferecer repetir; null = nao ha.
 */
public record OpenTodayResponse(
        LocalDate date,
        @JsonProperty("closed_today") boolean closedToday,
        @JsonProperty("work_status") ProfessionalStatus workStatus,
        @JsonProperty("operation_mode") OperationMode operationMode,
        @JsonProperty("accepting_new") boolean acceptingNew,
        @JsonProperty("agenda_released") boolean agendaReleased, // a agenda de hoje (DEC-577, 581)
        @JsonProperty("agenda_closed_today") boolean agendaClosedToday, // ele desligou o toggle hoje (DEC-583)
        // a hora em que o expediente de agora fecha; null se Fora ou sem hora
        @JsonProperty("closes_today") LocalTime closesToday,
        @JsonProperty("last_hours") Hours lastHours,
        @JsonProperty("last_lunch") Meal lastLunch,
        @JsonProperty("last_dinner") Meal lastDinner) {

    public record Hours(LocalTime opens, LocalTime closes) {

        public static Hours of(com.ospaulos.vupth.domain.establishment.valueObject.DayHours day) {
            return day == null ? null : new Hours(day.opens(), day.closes());
        }
    }

    public record Meal(LocalTime start, LocalTime end) {}
}
