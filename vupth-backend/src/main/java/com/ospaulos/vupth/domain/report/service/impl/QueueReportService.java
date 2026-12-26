package com.ospaulos.vupth.domain.report.service.impl;

import com.ospaulos.vupth.api.report.dto.response.QueueReportResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository.EstimateRow;
import com.ospaulos.vupth.domain.report.repository.QueueReportRepository.LeftRow;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * dados-da-fila-no-relatorio (DEC-310): o relatorio da fila do profissional. Separado do {@code /me/reports} para nao pesar nele
 * (historico-relatorios-lento): tres leituras em colunas soltas, sem carregar atendimentos inteiros.
 */
@Slf4j
@Service
@AllArgsConstructor
@Transactional(readOnly = true)
public class QueueReportService {

    /** Quantas saidas vem em {@code left.items}; o total conta todas. */
    public static final int MAX_ITEMS = 100;

    static final List<String> RESPONSES = List.of("OK", "NEED_TIME", "PASS_TURN", "LEFT", "VACANCY_TAKEN", "NO_RESPONSE");

    private static final OffsetDateTime DEFAULT_FROM = OffsetDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime DEFAULT_TO = OffsetDateTime.of(2100, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private final ProfessionalRepository professionalRepository;
    private final QueueReportRepository queueReportRepository;

    public QueueReportResponse report(UUID professionalId, LocalDate dateFrom, LocalDate dateTo) {
        Professional professional = professionalRepository.findById(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));
        OffsetDateTime from = dateFrom != null ? BusinessClock.startOfDay(dateFrom, professional.zone()) : DEFAULT_FROM;
        OffsetDateTime to = dateTo != null ? BusinessClock.endOfDayExclusive(dateTo, professional.zone()) : DEFAULT_TO;
        boolean positionShown = !Boolean.FALSE.equals(professional.getShowPosition());

        log.info("[Report] fila — professional={} from={} to={}", professionalId, from, to);
        return new QueueReportResponse(
                positionShown,
                left(queueReportRepository.findLeft(professionalId, from, to), positionShown),
                suddenDrop(queueReportRepository.findSuddenDropResponses(professionalId, from, to)),
                forecast(queueReportRepository.findEstimatesOfFinished(professionalId, from, to)));
    }

    static QueueReportResponse.Left left(List<LeftRow> rows, boolean positionShown) {
        long byProfessional = rows.stream().filter(r -> r.status() == AttendanceStatus.REMOVED).count();
        Double avgWaited = rows.stream().filter(r -> r.joinedAt() != null)
                .mapToLong(r -> minutes(r.joinedAt(), r.leftAt())).average().stream().boxed().findFirst().orElse(null);
        List<QueueReportResponse.LeftItem> items = rows.stream().limit(MAX_ITEMS)
                .map(r -> new QueueReportResponse.LeftItem(
                        r.attendanceId(), r.leftAt(),
                        r.status() == AttendanceStatus.REMOVED ? "PROFESSIONAL" : "CLIENT",
                        r.joinedAt() == null ? null : minutes(r.joinedAt(), r.leftAt()),
                        r.expectedStart(),
                        positionShown ? r.position() : null))
                .toList();
        return new QueueReportResponse.Left(rows.size(), rows.size() - byProfessional, byProfessional, round(avgWaited), items);
    }

    static QueueReportResponse.SuddenDrop suddenDrop(List<String> responses) {
        Map<String, Long> counts = new LinkedHashMap<>();
        RESPONSES.forEach(r -> counts.put(r, 0L));
        for (String r : responses) {
            counts.merge(r == null || !counts.containsKey(r) ? "NO_RESPONSE" : r, 1L, Long::sum);
        }
        return new QueueReportResponse.SuddenDrop(responses.size(), counts);
    }

    static QueueReportResponse.Forecast forecast(List<EstimateRow> rows) {
        Map<UUID, List<EstimateRow>> byAttendance = rows.stream()
                .collect(Collectors.groupingBy(EstimateRow::attendanceId, LinkedHashMap::new, Collectors.toList()));
        if (byAttendance.isEmpty()) {
            return new QueueReportResponse.Forecast(0, null, null, null);
        }
        double changes = byAttendance.values().stream().mapToInt(List::size).average().orElse(0);
        double first = byAttendance.values().stream()
                .mapToLong(l -> Math.abs(minutes(l.get(0).estimatedStart(), l.get(0).startedAt()))).average().orElse(0);
        double last = byAttendance.values().stream()
                .mapToLong(l -> { EstimateRow r = l.get(l.size() - 1); return Math.abs(minutes(r.estimatedStart(), r.startedAt())); })
                .average().orElse(0);
        return new QueueReportResponse.Forecast(byAttendance.size(), round(changes), round(first), round(last));
    }

    private static long minutes(OffsetDateTime a, OffsetDateTime b) {
        return Duration.between(a, b).toMinutes();
    }

    private static Double round(Double v) {
        return v == null ? null : Math.round(v * 10) / 10.0;
    }
}
