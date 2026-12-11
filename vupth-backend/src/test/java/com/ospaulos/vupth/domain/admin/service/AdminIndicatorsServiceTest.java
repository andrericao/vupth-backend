package com.ospaulos.vupth.domain.admin.service;

import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** indicadores-por-periodo: as contas com numeros pequenos e conferiveis a mao. */
class AdminIndicatorsServiceTest {

    private static final OffsetDateTime T = OffsetDateTime.of(2026, 9, 1, 13, 0, 0, 0, ZoneOffset.UTC); // 10h em Brasilia

    @Test
    @DisplayName("receita por hora, ocupacao, espera, nao comparecimento e retorno em 4/8/12 semanas")
    void indicators() {
        AttendanceRepository repo = mock(AttendanceRepository.class);
        UUID pro = UUID.randomUUID();
        UUID ana = UUID.randomUUID();
        UUID bia = UUID.randomUUID();
        List<Object[]> rows = new ArrayList<>();
        // Ana: chegou 10 min antes, 30 min de servico, R$ 40 com R$ 10 de desconto
        rows.add(new Object[]{ana, pro, T, T.plusMinutes(30), new BigDecimal("40"), new BigDecimal("10"), T.minusMinutes(10), null, 0});
        // Bia: marcou as 11h, comecou 11h20, 30 min, R$ 30
        rows.add(new Object[]{bia, pro, T.plusMinutes(80), T.plusMinutes(110), new BigDecimal("30"), BigDecimal.ZERO,
                T.minusDays(2), T.plusMinutes(60), 0});
        when(repo.indicatorRows(any(), any())).thenReturn(rows);
        when(repo.countNoShows(any(), any())).thenReturn(2L);
        List<Object[]> later = new ArrayList<>();
        later.add(new Object[]{ana, T});
        later.add(new Object[]{ana, T.plusWeeks(6)}); // Ana volta em 6 semanas
        later.add(new Object[]{bia, T.plusMinutes(80)});
        when(repo.finishedStartsOfClients(any(), any(), any())).thenReturn(later);

        var r = new AdminIndicatorsService(repo).indicators(T.minusDays(1), T.plusDays(1), T.plusWeeks(20));

        assertThat(r.finished()).isEqualTo(2);
        assertThat(r.serviceHours()).isEqualTo(1.0);
        assertThat(r.revenue()).isEqualByComparingTo("60");
        assertThat(r.revenuePerServiceHour()).isEqualByComparingTo("60");
        assertThat(r.chairOccupancyPercent()).isEqualTo(54.5); // 60 de 110 min
        assertThat(r.waitAvgMinutes()).isEqualTo(15.0);        // 10 e 20
        assertThat(r.noShowPercent()).isEqualTo(50.0);         // 2 de 4
        assertThat(r.clientReturn()).extracting(AdminIndicatorsService.ReturnRate::returned).containsExactly(0, 1, 1);
        assertThat(r.clientReturn()).extracting(AdminIndicatorsService.ReturnRate::eligible).containsExactly(2, 2, 2);
    }

    @Test
    @DisplayName("periodo sem nada: zeros e nulos, sem dividir por zero; janela de retorno ainda aberta nao conta")
    void empty() {
        AttendanceRepository repo = mock(AttendanceRepository.class);
        when(repo.indicatorRows(any(), any())).thenReturn(List.of());
        var r = new AdminIndicatorsService(repo).indicators(null, null, T);
        assertThat(r.revenuePerServiceHour()).isNull();
        assertThat(r.noShowPercent()).isNull();
        assertThat(r.clientReturn()).allMatch(x -> x.eligible() == 0 && x.percent() == null);
    }
}
