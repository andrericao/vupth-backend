package com.ospaulos.vupth.domain.admin.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * indicadores-por-periodo (pedido do Painel, 09/12). So numeros agregados, sem dado pessoal; atendimentos de teste fora.
 * <ul>
 *   <li><b>Retorno</b> em 4, 8 e 12 semanas: dos clientes com corte concluido no periodo, a parte que voltou (outro corte
 *   concluido) ate 28, 56 ou 84 dias depois do primeiro corte deles no periodo. So entra quem ja teve a janela inteira
 *   ({@code eligible}).</li>
 *   <li><b>Nao comparecimento:</b> marcados no periodo que nao aconteceram por falta do cliente (multa NO_SHOW), sobre esses
 *   mais os concluidos.</li>
 *   <li><b>Ocupacao da cadeira:</b> por profissional e dia, minutos de servico sobre o tempo do primeiro inicio ao ultimo fim.</li>
 *   <li><b>Receita por hora de servico:</b> o que os clientes pagaram (total menos desconto) sobre as horas de servico.</li>
 *   <li><b>Espera real:</b> de quem chegou sem marcar, da entrada na fila ao inicio; de quem marcou, do horario pedido ao
 *   inicio (atraso; adiantado conta zero). Media e mediana, em minutos.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminIndicatorsService {

    static final int DEFAULT_DAYS = 30;
    static final int[] RETURN_WEEKS = {4, 8, 12};

    private final AttendanceRepository attendanceRepository;

    public record ReturnRate(int weeks, int eligible, int returned, Double percent) {
    }

    public record Indicators(
            OffsetDateTime from, OffsetDateTime to,
            @JsonProperty("finished") int finished,
            @JsonProperty("client_return") List<ReturnRate> clientReturn,
            @JsonProperty("no_shows") long noShows,
            @JsonProperty("no_show_percent") Double noShowPercent,
            @JsonProperty("chair_occupancy_percent") Double chairOccupancyPercent,
            @JsonProperty("service_hours") double serviceHours,
            @JsonProperty("revenue") BigDecimal revenue,
            @JsonProperty("revenue_per_service_hour") BigDecimal revenuePerServiceHour,
            @JsonProperty("wait_avg_minutes") Double waitAvgMinutes,
            @JsonProperty("wait_median_minutes") Double waitMedianMinutes) {
    }

    public Indicators indicators(OffsetDateTime from, OffsetDateTime to) {
        return indicators(from, to, OffsetDateTime.now());
    }

    Indicators indicators(OffsetDateTime from, OffsetDateTime to, OffsetDateTime now) {
        OffsetDateTime end = to == null ? now : to;
        OffsetDateTime start = from == null ? end.minusDays(DEFAULT_DAYS) : from;
        List<Object[]> rows = attendanceRepository.indicatorRows(start, end);

        long serviceMinutes = 0;
        BigDecimal revenue = BigDecimal.ZERO;
        List<Long> waits = new ArrayList<>();
        Map<UUID, OffsetDateTime> firstCut = new HashMap<>();
        Map<String, long[]> chairDays = new HashMap<>(); // profissional|dia -> [servico, primeiro inicio, ultimo fim] (epoch s)
        for (Object[] r : rows) {
            UUID client = (UUID) r[0];
            UUID pro = (UUID) r[1];
            OffsetDateTime s = (OffsetDateTime) r[2];
            OffsetDateTime e = (OffsetDateTime) r[3];
            BigDecimal total = (BigDecimal) r[4];
            BigDecimal discount = (BigDecimal) r[5];
            OffsetDateTime created = (OffsetDateTime) r[6];
            OffsetDateTime desired = (OffsetDateTime) r[7];
            int paused = r[8] == null ? 0 : ((Number) r[8]).intValue();
            if (s == null) {
                continue;
            }
            if (e != null && e.isAfter(s)) {
                long minutes = Math.max(0, Duration.between(s, e).toMinutes() - paused);
                serviceMinutes += minutes;
                String key = pro + "|" + BusinessClock.dateAt(s);
                long[] day = chairDays.computeIfAbsent(key, k -> new long[]{0, Long.MAX_VALUE, Long.MIN_VALUE});
                day[0] += minutes;
                day[1] = Math.min(day[1], s.toEpochSecond());
                day[2] = Math.max(day[2], e.toEpochSecond());
            }
            if (total != null) {
                revenue = revenue.add(total.subtract(discount == null ? BigDecimal.ZERO : discount));
            }
            OffsetDateTime waitFrom = desired != null ? desired : created;
            if (waitFrom != null) {
                waits.add(Math.max(0, Duration.between(waitFrom, s).toMinutes()));
            }
            if (client != null) {
                firstCut.merge(client, s, (a, b) -> a.isBefore(b) ? a : b);
            }
        }

        long busy = 0;
        long span = 0;
        for (long[] day : chairDays.values()) {
            busy += day[0];
            span += Math.max(day[0], (day[2] - day[1]) / 60);
        }
        long noShows = attendanceRepository.countNoShows(start, end);
        double hours = serviceMinutes / 60.0;
        Collections.sort(waits);
        return new Indicators(start, end, rows.size(), returns(firstCut, start, end, now), noShows,
                percent(noShows, noShows + rows.size()), percent(busy, span), Math.round(hours * 100) / 100.0,
                revenue.setScale(2, RoundingMode.HALF_UP),
                serviceMinutes == 0 ? null : revenue.multiply(BigDecimal.valueOf(60))
                        .divide(BigDecimal.valueOf(serviceMinutes), 2, RoundingMode.HALF_UP),
                waits.isEmpty() ? null : round1(waits.stream().mapToLong(Long::longValue).average().orElse(0)),
                waits.isEmpty() ? null : round1(median(waits)));
    }

    private List<ReturnRate> returns(Map<UUID, OffsetDateTime> firstCut, OffsetDateTime start, OffsetDateTime end,
                                     OffsetDateTime now) {
        Map<UUID, List<OffsetDateTime>> later = new HashMap<>();
        if (!firstCut.isEmpty()) {
            OffsetDateTime until = end.plusWeeks(RETURN_WEEKS[RETURN_WEEKS.length - 1]);
            for (Object[] r : attendanceRepository.finishedStartsOfClients(firstCut.keySet(), start, until)) {
                later.computeIfAbsent((UUID) r[0], k -> new ArrayList<>()).add((OffsetDateTime) r[1]);
            }
        }
        List<ReturnRate> out = new ArrayList<>();
        for (int weeks : RETURN_WEEKS) {
            int eligible = 0;
            int returned = 0;
            for (var entry : firstCut.entrySet()) {
                OffsetDateTime base = entry.getValue();
                OffsetDateTime limit = base.plusWeeks(weeks);
                if (limit.isAfter(now)) {
                    continue; // a janela ainda nao terminou
                }
                eligible++;
                boolean back = later.getOrDefault(entry.getKey(), List.of()).stream()
                        .anyMatch(t -> t.isAfter(base) && !t.isAfter(limit));
                if (back) {
                    returned++;
                }
            }
            out.add(new ReturnRate(weeks, eligible, returned, percent(returned, eligible)));
        }
        return out;
    }

    private static Double percent(long part, long whole) {
        return whole == 0 ? null : round1(100.0 * part / whole);
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static double median(List<Long> sorted) {
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }
}
