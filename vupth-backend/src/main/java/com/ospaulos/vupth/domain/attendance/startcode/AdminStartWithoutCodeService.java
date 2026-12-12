package com.ospaulos.vupth.domain.attendance.startcode;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Painel (DEC-303): quem inicia muito sem codigo, do que mais inicia sem codigo (em proporcao) para o que menos. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminStartWithoutCodeService {

    static final int DEFAULT_DAYS = 30;

    private final AttendanceRepository attendanceRepository;
    private final ProfessionalRepository professionalRepository;

    public record Row(
            @JsonProperty("professional_id") UUID professionalId,
            @JsonProperty("professional_name") String professionalName,
            @JsonProperty("establishment_name") String establishmentName,
            long started,
            @JsonProperty("without_code") long withoutCode,
            long contested,
            @JsonProperty("without_code_percent") int withoutCodePercent) {
    }

    public record Report(OffsetDateTime from, OffsetDateTime to, List<Row> items) {
    }

    public Report report(OffsetDateTime from, OffsetDateTime to) {
        OffsetDateTime end = to == null ? OffsetDateTime.now() : to;
        OffsetDateTime start = from == null ? end.minusDays(DEFAULT_DAYS) : from;
        List<Object[]> stats = attendanceRepository.startWithoutCodeStats(start, end);
        Map<UUID, Professional> pros = professionalRepository
                .findAllById(stats.stream().map(r -> (UUID) r[0]).toList()).stream()
                .collect(Collectors.toMap(Professional::getId, Function.identity()));
        List<Row> rows = stats.stream().map(r -> {
            UUID id = (UUID) r[0];
            long started = ((Number) r[1]).longValue();
            long without = r[2] == null ? 0 : ((Number) r[2]).longValue();
            long contested = r[3] == null ? 0 : ((Number) r[3]).longValue();
            Professional p = pros.get(id);
            return new Row(id, p == null ? null : p.getName(),
                    p == null || p.getEstablishment() == null ? null : p.getEstablishment().getName(),
                    started, without, contested, started == 0 ? 0 : (int) Math.round(100.0 * without / started));
        }).sorted(Comparator.comparingInt(Row::withoutCodePercent).reversed().thenComparing(Row::withoutCode, Comparator.reverseOrder()))
                .toList();
        return new Report(start, end, rows);
    }
}
