package com.ospaulos.vupth.domain.queue.offer.service.impl;

import com.ospaulos.vupth.domain.shared.BusinessClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** DEC-292: o aviso a quem esta na fila sobre um pedido de fora da fila. */
class OutOfQueueNoticeTest {

    private static OffsetDateTime at(int hour, int minute) {
        return LocalDate.of(2026, 12, 2).atTime(LocalTime.of(hour, minute))
                .atZone(BusinessClock.zone()).toOffsetDateTime();
    }

    @Test
    @DisplayName("horario e prazo: 'Gostaria de adiar seu atendimento para HH:MM? Vale por N minutos.'")
    void full() {
        OffsetDateTime now = at(14, 0).plusSeconds(1); // o aviso sai logo depois de criar
        assertThat(SwapOfferServiceImpl.outOfQueueNotice(at(15, 40), at(14, 30), now, null))
                .isEqualTo("Solicitação de troca registrada. Gostaria de adiar seu atendimento para 15:40? Vale por 30 minutos.")
                .doesNotContain("fim");
    }

    @Test
    @DisplayName("um minuto: singular")
    void oneMinute() {
        assertThat(SwapOfferServiceImpl.outOfQueueNotice(at(15, 40), at(14, 1), at(14, 0), null))
                .endsWith("Vale por 1 minuto.");
    }

    @Test
    @DisplayName("sem prazo (app antigo) e sem horario estimavel: so a pergunta")
    void noTimes() {
        assertThat(SwapOfferServiceImpl.outOfQueueNotice(null, null, at(14, 0), null))
                .isEqualTo("Solicitação de troca registrada. Gostaria de adiar seu atendimento?");
    }

    @Test
    @DisplayName("prazo ja vencido: nunca menos de 1 minuto")
    void expired() {
        assertThat(SwapOfferServiceImpl.outOfQueueNotice(at(15, 0), at(13, 0), at(14, 0), null))
                .endsWith("para 15:00? Vale por 1 minuto.");
    }
}
