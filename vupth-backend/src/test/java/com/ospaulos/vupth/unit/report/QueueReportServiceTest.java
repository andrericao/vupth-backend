package com.ospaulos.vupth.unit.report;

import com.ospaulos.vupth.api.report.dto.response.QueueReportResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository.EstimateRow;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository.LeftRow;
import com.ospaulos.vupth.domain.report.service.impl.QueueReportService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** dados-da-fila-no-relatorio (DEC-310): as contas do relatorio da fila. */
class QueueReportServiceTest {

    private final ProfessionalRepository professionals = mock(ProfessionalRepository.class);
    private final QueueReportRepository rows = mock(QueueReportRepository.class);
    private final QueueReportService service = new QueueReportService(professionals, rows);
    private final UUID proId = UUID.randomUUID();
    private final OffsetDateTime t = OffsetDateTime.parse("2026-12-10T10:00:00-03:00");

    private Professional pro(Boolean showPosition) {
        Professional p = mock(Professional.class);
        when(p.getShowPosition()).thenReturn(showPosition);
        when(professionals.findById(proId)).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    @DisplayName("saidas: quem tirou, espera ate a saida, media e posicao")
    void left() {
        pro(true);
        when(rows.findLeft(eq(proId), any(), any())).thenReturn(List.of(
                new LeftRow(UUID.randomUUID(), AttendanceStatus.CANCELLED, t, t.plusMinutes(20), t.plusMinutes(40), 3),
                new LeftRow(UUID.randomUUID(), AttendanceStatus.REMOVED, t, t.plusMinutes(10), null, 1),
                new LeftRow(UUID.randomUUID(), AttendanceStatus.CANCELLED, null, t, null, null)));
        when(rows.findSuddenDropResponses(eq(proId), any(), any())).thenReturn(List.of());
        when(rows.findEstimatesOfFinished(eq(proId), any(), any())).thenReturn(List.of());

        QueueReportResponse r = service.report(proId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31));

        assertThat(r.positionShown()).isTrue();
        assertThat(r.left().total()).isEqualTo(3);
        assertThat(r.left().byClient()).isEqualTo(2);
        assertThat(r.left().byProfessional()).isEqualTo(1);
        assertThat(r.left().avgWaitedMinutes()).isEqualTo(15.0);
        assertThat(r.left().items().get(0).by()).isEqualTo("CLIENT");
        assertThat(r.left().items().get(0).waitedMinutes()).isEqualTo(20L);
        assertThat(r.left().items().get(0).position()).isEqualTo(3);
        assertThat(r.left().items().get(1).by()).isEqualTo("PROFESSIONAL");
        assertThat(r.left().items().get(2).waitedMinutes()).isNull();
        assertThat(r.suddenDrop().total()).isZero();
        assertThat(r.forecast().attendances()).isZero();
        assertThat(r.forecast().firstErrorAvgMinutes()).isNull();
    }

    @Test
    @DisplayName("exibicao de posicao desligada: posicao nula; lista limitada; sem saidas a media e nula")
    void positionHiddenAndLimit() {
        pro(false);
        List<LeftRow> many = new ArrayList<>();
        for (int i = 0; i < QueueReportService.MAX_ITEMS + 5; i++) {
            many.add(new LeftRow(UUID.randomUUID(), AttendanceStatus.CANCELLED, t, t.plusMinutes(5), null, 2));
        }
        when(rows.findLeft(eq(proId), any(), any())).thenReturn(many);
        when(rows.findSuddenDropResponses(eq(proId), any(), any())).thenReturn(List.of());
        when(rows.findEstimatesOfFinished(eq(proId), any(), any())).thenReturn(List.of());

        QueueReportResponse r = service.report(proId, null, null);

        assertThat(r.positionShown()).isFalse();
        assertThat(r.left().total()).isEqualTo(QueueReportService.MAX_ITEMS + 5);
        assertThat(r.left().items()).hasSize(QueueReportService.MAX_ITEMS).allMatch(i -> i.position() == null);

        when(rows.findLeft(eq(proId), any(), any())).thenReturn(List.of());
        assertThat(service.report(proId, null, null).left().avgWaitedMinutes()).isNull();
    }

    @Test
    @DisplayName("queda brusca: as seis respostas sempre presentes; nula ou desconhecida conta como NO_RESPONSE")
    void suddenDrop() {
        pro(null);
        when(rows.findLeft(eq(proId), any(), any())).thenReturn(List.of());
        when(rows.findSuddenDropResponses(eq(proId), any(), any()))
                .thenReturn(Arrays.asList("OK", "OK", "PASS_TURN", null, "XYZ"));
        when(rows.findEstimatesOfFinished(eq(proId), any(), any())).thenReturn(List.of());

        QueueReportResponse r = service.report(proId, null, null);

        assertThat(r.positionShown()).isTrue();
        assertThat(r.suddenDrop().total()).isEqualTo(5);
        assertThat(r.suddenDrop().responses()).containsOnlyKeys("OK", "NEED_TIME", "PASS_TURN", "LEFT", "VACANCY_TAKEN", "NO_RESPONSE");
        assertThat(r.suddenDrop().responses().get("OK")).isEqualTo(2);
        assertThat(r.suddenDrop().responses().get("PASS_TURN")).isEqualTo(1);
        assertThat(r.suddenDrop().responses().get("NO_RESPONSE")).isEqualTo(2);
        assertThat(r.suddenDrop().responses().get("LEFT")).isZero();
    }

    @Test
    @DisplayName("previsao: erro absoluto da primeira e da ultima, media por atendimento")
    void forecast() {
        pro(true);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(rows.findLeft(eq(proId), any(), any())).thenReturn(List.of());
        when(rows.findSuddenDropResponses(eq(proId), any(), any())).thenReturn(List.of());
        when(rows.findEstimatesOfFinished(eq(proId), any(), any())).thenReturn(List.of(
                new EstimateRow(a, t.minusMinutes(10), t),   // 1a de a: 10 min adiantada
                new EstimateRow(a, t.plusMinutes(4), t),     // ultima de a: 4 min atrasada
                new EstimateRow(b, t.plusMinutes(20), t)));  // b: uma so, 20 min

        QueueReportResponse.Forecast f = service.report(proId, null, null).forecast();

        assertThat(f.attendances()).isEqualTo(2);
        assertThat(f.avgChanges()).isEqualTo(1.5);
        assertThat(f.firstErrorAvgMinutes()).isEqualTo(15.0);
        assertThat(f.lastErrorAvgMinutes()).isEqualTo(12.0);
    }

    @Test
    @DisplayName("profissional inexistente: ProfessionalNotFoundException")
    void notFound() {
        when(professionals.findById(proId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.report(proId, null, null)).isInstanceOf(ProfessionalNotFoundException.class);
    }
}
