package com.ospaulos.vupth.domain.debt.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.payment.PaymentMethod;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static java.math.BigDecimal.ZERO;

/**
 * divida-detalhada-para-o-painel (DEC-420/427): o saldo em aberto de um profissional separado em multa por fora, valor do app e
 * abatimentos. A conta fecha sempre: multa + valor do app - abatimentos = total, o mesmo de {@code GET /admin/debts}. Sem o nome do
 * cliente: o id do atendimento basta para o Suporte achar o caso.
 */
@Service
@RequiredArgsConstructor
public class DebtDetailService {

    private final ProfessionalDebtRepository debts;
    private final AttendanceRepository attendances;
    private final ClientPenaltyEventRepository penalties;

    /** Uma linha por atendimento. Os tres valores sao positivos (ou zero); o abatimento desconta. */
    public record Line(
            @JsonProperty("appointment_id") UUID appointmentId,
            @JsonProperty("attendance_at") OffsetDateTime attendanceAt,
            @JsonProperty("service_names") List<String> serviceNames,
            @JsonProperty("paid_amount") BigDecimal paidAmount,
            @JsonProperty("payment_method") PaymentMethod paymentMethod,
            @JsonProperty("penalty_amount") BigDecimal penaltyAmount,
            @JsonProperty("app_amount") BigDecimal appAmount,
            @JsonProperty("abated_amount") BigDecimal abatedAmount,
            @JsonProperty("created_at") OffsetDateTime createdAt) {
    }

    public record Part(
            @JsonProperty("total") BigDecimal total,
            @JsonProperty("penalty_amount") BigDecimal penaltyAmount,
            @JsonProperty("app_amount") BigDecimal appAmount,
            @JsonProperty("abated_amount") BigDecimal abatedAmount,
            @JsonProperty("items") List<Line> items) {
    }

    public record Detail(
            @JsonProperty("professional_id") UUID professionalId,
            @JsonProperty("real") Part real,
            @JsonProperty("simulated") Part simulated) {
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID professionalId) {
        return new Detail(professionalId, part(professionalId, false), part(professionalId, true));
    }

    private Part part(UUID professionalId, boolean simulated) {
        List<ProfessionalDebt> rows = debts.findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, simulated);
        List<UUID> ids = rows.stream().map(ProfessionalDebt::getAttendanceId).distinct().toList();
        Map<UUID, Attendance> byId = ids.isEmpty() ? Map.of()
                : attendances.findAllById(ids).stream().collect(Collectors.toMap(Attendance::getId, Function.identity()));
        Map<UUID, BigDecimal> carried = ids.isEmpty() ? Map.of()
                : penalties.findByChargedAttendanceIdInOrderByCreatedAtAsc(ids).stream()
                .filter(e -> e.getAmount() != null && e.getAmount().signum() > 0)
                .collect(Collectors.groupingBy(ClientPenaltyEvent::getChargedAttendanceId,
                        Collectors.reducing(ZERO, ClientPenaltyEvent::getAmount, BigDecimal::add)));
        List<Line> lines = rows.stream()
                .sorted(Comparator.comparing(ProfessionalDebt::getCreatedAt).reversed())
                .map(d -> line(d, byId.get(d.getAttendanceId()), carried.getOrDefault(d.getAttendanceId(), ZERO)))
                .toList();
        BigDecimal penalty = sum(lines, Line::penaltyAmount);
        BigDecimal app = sum(lines, Line::appAmount);
        BigDecimal abated = sum(lines, Line::abatedAmount);
        return new Part(penalty.add(app).subtract(abated), penalty, app, abated, lines);
    }

    private static Line line(ProfessionalDebt d, Attendance a, BigDecimal carried) {
        boolean abatement = d.getOrigin() == DebtOrigin.ABATEMENT;
        BigDecimal penalty = abatement || a == null ? ZERO : penaltyIn(d.getAmount(), a, carried);
        BigDecimal app = abatement ? ZERO : d.getAmount().subtract(penalty);
        BigDecimal abated = abatement ? d.getAmount().negate() : ZERO;
        if (a == null) {
            return new Line(d.getAttendanceId(), null, List.of(), null, null, penalty, app, abated, d.getCreatedAt());
        }
        return new Line(d.getAttendanceId(), a.getStartTime() != null ? a.getStartTime() : a.getScheduledTime(),
                ProfessionalDebtService.serviceNames(a), received(a), a.getPaymentMethod(), penalty, app, abated, d.getCreatedAt());
    }

    /**
     * Quanto da divida e multa. A divida gravada e um valor so (recebido menos a parte do profissional), e a multa esta nela so quando o
     * profissional a recebeu: o que passou do valor do servico, ate a multa do atendimento e ate a propria divida. Se o valor gravado
     * nao e o dessa conta, a divida e so a metade do app no encaixe (DEC-136) e nao leva multa.
     */
    private static BigDecimal penaltyIn(BigDecimal debt, Attendance a, BigDecimal carried) {
        if (carried.signum() <= 0 || a.getProReceives() == null) {
            return ZERO;
        }
        BigDecimal entitled = a.getProReceives().add(a.getFitInProfessionalShare());
        if (received(a).subtract(entitled.min(a.getAmountDue())).compareTo(debt) != 0) {
            return ZERO;
        }
        return received(a).subtract(a.getAmountDue()).max(ZERO).min(carried).min(debt);
    }

    private static BigDecimal received(Attendance a) {
        return a.getReceivedAmount() != null ? a.getReceivedAmount() : a.getAmountDue();
    }

    private static BigDecimal sum(List<Line> lines, Function<Line, BigDecimal> value) {
        return lines.stream().map(value).reduce(ZERO, BigDecimal::add);
    }
}
