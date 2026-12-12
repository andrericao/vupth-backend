package com.ospaulos.vupth.domain.queue.swap.service.impl;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.queue.service.ClientWaitCalculator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** convite-de-troca-com-horario (DEC-281): o titulo do push do pedido de troca traz a hora, sem nome. */
class SwapRequestTitleTest {

    private final ClientWaitCalculator calculator = mock(ClientWaitCalculator.class);
    private final QueueSwapServiceImpl service =
            new QueueSwapServiceImpl(null, null, null, null, null, null, calculator, null);

    @Test
    @DisplayName("com estimativa: a vez de quem pediu, no fuso da loja (UTC 17:00 = 14:00 em Brasilia)")
    void titleWithTime() {
        Attendance proposer = new Attendance();
        OffsetDateTime now = OffsetDateTime.parse("2026-12-01T16:35:00Z");
        when(calculator.clientWaitMinutes(proposer, now)).thenReturn(OptionalInt.of(25));

        assertThat(service.swapRequestTitle(proposer, now)).isEqualTo("Trocar e ser atendido às 14:00?");
    }

    @Test
    @DisplayName("sem estimativa: fica o titulo de antes")
    void titleWithoutEstimate() {
        Attendance proposer = new Attendance();
        OffsetDateTime now = OffsetDateTime.now();
        when(calculator.clientWaitMinutes(proposer, now)).thenReturn(OptionalInt.empty());

        assertThat(service.swapRequestTitle(proposer, now)).isEqualTo("Pedido de troca de posição");
    }

    @Test
    @DisplayName("o titulo cabe no push (bem abaixo do limite do aviso)")
    void titleIsShort() {
        assertThat(QueueSwapServiceImpl.swapRequestTitle(OffsetDateTime.parse("2026-12-01T23:59:00Z")))
                .isEqualTo("Trocar e ser atendido às 20:59?")
                .hasSizeLessThan(40);
    }
}
