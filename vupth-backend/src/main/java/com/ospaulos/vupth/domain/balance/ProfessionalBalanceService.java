package com.ospaulos.vupth.domain.balance;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.model.CampaignType;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.feature.ProfessionalFeeService;
import com.ospaulos.vupth.domain.referral.model.ProfessionalPayment;
import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.repository.ProfessionalPaymentRepository;
import com.ospaulos.vupth.domain.referral.repository.ReferralCreditRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * saldo-com-filtro (BAK-13, DEC-385/386/389/399/400/403/404): o saldo do profissional em duas abas, Saldo e Pendentes, lido do que ja
 * existe (sem tabela nova).
 *
 * <p><b>Saldo</b> (o que ja foi pago): o extrato do periodo, com filtro de origem. Servicos: o corte (o que entrou no bolso: pelo Asaas,
 * a parte dele; recebido por fora, o valor cheio, e a parte do app sai depois como abatimento ou acerto), o reembolso do cupom pago
 * pelo app (DEC-400: e servico) e as saidas da divida com o app (abatimento e acerto, DEC-403). Bonificacao: o pagamento da campanha
 * por link e o estorno dele.</p>
 *
 * <p><b>Pendentes</b> (nao seguem o periodo): a receber (bonificacao travada ou a pagar e reembolso de cupom em aberto, com a quarta
 * do pagamento, DEC-404) e a pagar (a divida real em aberto).</p>
 */
@Service
@RequiredArgsConstructor
public class ProfessionalBalanceService {

    public enum Origin { SERVICE, BONUS }

    public enum Direction { IN, OUT }

    public enum Type { CUT, COUPON_REFUND, COUPON_REFUND_REVERSAL, DEBT_ABATEMENT, DEBT_SETTLED, BONUS, BONUS_REVERSAL }

    public enum PendingType { BONUS, COUPON_REFUND, DEBT }

    private final AttendanceRepository attendanceRepository;
    private final ProfessionalDebtRepository debtRepository;
    private final ProfessionalPaymentRepository paymentRepository;
    private final CampaignRepository campaignRepository;
    private final ReferralCreditRepository referralCreditRepository;
    private final CouponCreditRepository couponCreditRepository;
    private final ProfessionalFeeService feeService;

    /** Uma linha do extrato. {@code amount} sempre positivo; a direcao diz se entra ou sai. */
    public record Line(
            @JsonProperty("date") OffsetDateTime date,
            @JsonProperty("origin") Origin origin,
            @JsonProperty("type") Type type,
            @JsonProperty("direction") Direction direction,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("title") String title,
            @JsonProperty("client_first_name") String clientFirstName,
            @JsonProperty("campaign_name") String campaignName,
            @JsonProperty("attendance_id") UUID attendanceId) {

        BigDecimal signed() {
            return direction == Direction.IN ? amount : amount.negate();
        }
    }

    /** Um pendente. {@code expected_on}: a quarta do pagamento (DEC-404); nulo no premio travado e na divida. */
    public record Pending(
            @JsonProperty("type") PendingType type,
            @JsonProperty("origin") Origin origin,
            @JsonProperty("direction") Direction direction,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("status") String status,
            @JsonProperty("campaign_name") String campaignName,
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("created_at") OffsetDateTime createdAt,
            @JsonProperty("expected_on") LocalDate expectedOn) {
    }

    public record Balance(
            @JsonProperty("date_from") LocalDate dateFrom,
            @JsonProperty("date_to") LocalDate dateTo,
            @JsonProperty("origin") Origin origin,
            @JsonProperty("balance") BigDecimal balance,
            @JsonProperty("services") BigDecimal services,
            @JsonProperty("bonus") BigDecimal bonus,
            @JsonProperty("to_receive") BigDecimal toReceive,
            @JsonProperty("to_pay") BigDecimal toPay,
            @JsonProperty("pending_count") int pendingCount,
            @JsonProperty("pending") List<Pending> pending) {
    }

    public record Statement(
            @JsonProperty("date_from") LocalDate dateFrom,
            @JsonProperty("date_to") LocalDate dateTo,
            @JsonProperty("origin") Origin origin,
            @JsonProperty("page") int page,
            @JsonProperty("size") int size,
            @JsonProperty("total") int total,
            @JsonProperty("items") List<Line> items) {
    }

    /** O periodo pedido: dias inclusos, no fuso da loja; sem datas, o mes corrente. */
    public record Period(LocalDate from, LocalDate to) {
        public static Period of(LocalDate from, LocalDate to) {
            LocalDate today = BusinessClock.today();
            LocalDate start = from != null ? from : (to != null ? to.withDayOfMonth(1) : today.withDayOfMonth(1));
            LocalDate end = to != null ? to : (from != null ? from.with(TemporalAdjusters.lastDayOfMonth()) : today.with(TemporalAdjusters.lastDayOfMonth()));
            return start.isAfter(end) ? new Period(end, start) : new Period(start, end);
        }

        OffsetDateTime fromAt() {
            return BusinessClock.at(from, LocalTime.MIDNIGHT);
        }

        OffsetDateTime toAt() {
            return BusinessClock.at(to.plusDays(1), LocalTime.MIDNIGHT);
        }

        boolean contains(OffsetDateTime at) {
            return at != null && !at.isBefore(fromAt()) && at.isBefore(toAt());
        }
    }

    /** DEC-404: o ganho fecha no domingo da semana dele e e pago na quarta seguinte. */
    public static LocalDate payoutWednesday(OffsetDateTime earnedAt) {
        LocalDate monday = BusinessClock.dateAt(earnedAt).with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        return monday.plusDays(9);
    }

    @Transactional(readOnly = true)
    public Balance balance(UUID professionalId, LocalDate from, LocalDate to, Origin origin) {
        Period period = Period.of(from, to);
        List<Line> lines = lines(professionalId, period);
        BigDecimal services = sum(lines, Origin.SERVICE);
        BigDecimal bonus = sum(lines, Origin.BONUS);
        BigDecimal balance = origin == null ? services.add(bonus) : (origin == Origin.SERVICE ? services : bonus);
        List<Pending> pending = pending(professionalId);
        BigDecimal toReceive = pending.stream().filter(p -> p.direction() == Direction.IN).map(Pending::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal toPay = pending.stream().filter(p -> p.direction() == Direction.OUT).map(Pending::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Balance(period.from(), period.to(), origin, balance, services, bonus, toReceive, toPay, pending.size(), pending);
    }

    @Transactional(readOnly = true)
    public Statement statement(UUID professionalId, LocalDate from, LocalDate to, Origin origin, Integer page, Integer size) {
        Period period = Period.of(from, to);
        // page/size fora da faixa: 422, como na vitrine
        com.ospaulos.vupth.domain.establishment.valueObject.ShowcasePage pg =
                com.ospaulos.vupth.domain.establishment.valueObject.ShowcasePage.from(page == null ? 0 : page, size);
        List<Line> all = lines(professionalId, period).stream()
                .filter(l -> origin == null || l.origin() == origin)
                .toList();
        return new Statement(period.from(), period.to(), origin, pg.page(), pg.size(), all.size(), pg.slice(all));
    }

    private static BigDecimal sum(List<Line> lines, Origin origin) {
        return lines.stream().filter(l -> l.origin() == origin).map(Line::signed).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Todas as linhas do periodo, da mais nova a mais antiga. */
    List<Line> lines(UUID professionalId, Period period) {
        List<Line> lines = new ArrayList<>();
        List<ProfessionalDebt> debts = debtRepository.findByProfessionalIdOrderByCreatedAtDesc(professionalId).stream()
                .filter(d -> !d.isSimulated())
                .filter(d -> d.getStatus() != DebtStatus.PENDING && d.getStatus() != DebtStatus.CANCELED)
                .toList();
        lines.addAll(cuts(professionalId, period, debts));
        lines.addAll(debtLines(debts, period));
        lines.addAll(paymentLines(professionalId, period));
        lines.sort(Comparator.comparing(Line::date, Comparator.nullsLast(Comparator.reverseOrder())));
        return lines;
    }

    /** O corte pago no periodo (pelo fim do atendimento): o que entrou no bolso do profissional. Pagamento em aberto fica de fora. */
    private List<Line> cuts(UUID professionalId, Period period, List<ProfessionalDebt> debts) {
        // a consulta e pelo horario marcado: um dia de folga de cada lado, e o fim do atendimento decide
        List<Attendance> finished = attendanceRepository.findFinishedByProfessionalBetween(professionalId,
                period.fromAt().minusDays(1), period.toAt().plusDays(1));
        java.util.Set<UUID> paidOutside = debts.stream().filter(d -> d.getOrigin() == DebtOrigin.PAID_OUTSIDE)
                .map(ProfessionalDebt::getAttendanceId).collect(Collectors.toSet());
        boolean feesActive = feeService.active(professionalId);
        List<Line> lines = new ArrayList<>();
        for (Attendance a : finished) {
            OffsetDateTime at = a.getEndTime() != null ? a.getEndTime() : a.getScheduledTime();
            if (!period.contains(at)) {
                continue;
            }
            if (a.getEffectivePaymentStatus() != null && a.getEffectivePaymentStatus().isOpen()) {
                continue;
            }
            BigDecimal amount = paidOutside.contains(a.getId())
                    ? (a.getReceivedAmount() != null ? a.getReceivedAmount() : a.getAmountDue())
                    : ProfessionalFeeService.entitled(a, feesActive);
            if (amount == null) {
                amount = a.getTotalValue();
            }
            if (amount == null || amount.signum() <= 0) {
                continue;
            }
            lines.add(new Line(at, Origin.SERVICE, Type.CUT, Direction.IN, amount, serviceTitle(a),
                    a.getClient() != null ? a.getClient().getFirstName() : a.getGuestName(), null, a.getId()));
        }
        return lines;
    }

    private static String serviceTitle(Attendance a) {
        if (a.getServiceItems() == null) {
            return null;
        }
        List<String> names = a.getServiceItems().stream()
                .map(s -> s.getCustomName() != null && !s.getCustomName().isBlank() ? s.getCustomName()
                        : s.getServiceItemType() != null ? s.getServiceItemType().getDisplayName() : null)
                .filter(Objects::nonNull).toList();
        return names.isEmpty() ? null : String.join(" + ", names);
    }

    /** Saidas da divida (DEC-403): cada abatimento e cada acerto (as linhas quitadas juntas), no periodo. */
    private static List<Line> debtLines(List<ProfessionalDebt> debts, Period period) {
        List<Line> lines = new ArrayList<>();
        for (ProfessionalDebt d : debts) {
            if (d.getOrigin() == DebtOrigin.ABATEMENT && d.getStatus() != DebtStatus.WAIVED && period.contains(d.getCreatedAt())) {
                lines.add(new Line(d.getCreatedAt(), Origin.SERVICE, Type.DEBT_ABATEMENT, Direction.OUT, d.getAmount().abs(),
                        null, null, null, d.getAttendanceId()));
            }
        }
        // o acerto paga a divida aberta inteira de uma vez: uma linha por momento de quitacao, o valor ja descontado dos abatimentos
        Map<OffsetDateTime, BigDecimal> settled = new HashMap<>();
        for (ProfessionalDebt d : debts) {
            if (d.getStatus() == DebtStatus.SETTLED && d.getSettledAt() != null && period.contains(d.getSettledAt())) {
                settled.merge(d.getSettledAt(), d.getAmount(), BigDecimal::add);
            }
        }
        settled.forEach((at, amount) -> {
            if (amount.signum() > 0) {
                lines.add(new Line(at, Origin.SERVICE, Type.DEBT_SETTLED, Direction.OUT, amount, null, null, null, null));
            }
        });
        return lines;
    }

    /** O que o app pagou pelo Painel no periodo: bonificacao por link (BONUS) e reembolso do cupom (servico, DEC-400). */
    private List<Line> paymentLines(UUID professionalId, Period period) {
        List<ProfessionalPayment> payments = paymentRepository.findByProfessionalIdOrderByPaidAtDesc(professionalId).stream()
                .filter(p -> period.contains(p.getPaidAt())).toList();
        Map<UUID, Campaign> campaigns = campaigns(payments.stream().map(ProfessionalPayment::getCampaignId).toList());
        List<Line> lines = new ArrayList<>();
        for (ProfessionalPayment p : payments) {
            Campaign c = campaigns.get(p.getCampaignId());
            boolean bonus = c == null || c.getType() == CampaignType.REFERRAL_BONUS;
            boolean reversal = p.getType() == ProfessionalPayment.Type.REVERSAL;
            Type type = bonus ? (reversal ? Type.BONUS_REVERSAL : Type.BONUS)
                    : (reversal ? Type.COUPON_REFUND_REVERSAL : Type.COUPON_REFUND);
            lines.add(new Line(p.getPaidAt(), bonus ? Origin.BONUS : Origin.SERVICE, type,
                    reversal ? Direction.OUT : Direction.IN, p.getAmount().abs(), null, null, c == null ? null : c.getName(), null));
        }
        return lines;
    }

    private Map<UUID, Campaign> campaigns(List<UUID> ids) {
        List<UUID> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return campaignRepository.findAllById(distinct).stream().collect(Collectors.toMap(Campaign::getId, Function.identity()));
    }

    /** Pendentes, de hoje: o a receber (mais antigo primeiro) e depois o a pagar. */
    List<Pending> pending(UUID professionalId) {
        List<ReferralCredit> referral = referralCreditRepository.findByBeneficiaryIdOrderByCreatedAtDesc(professionalId).stream()
                .filter(c -> c.getPaidAt() == null && !c.isTest()).toList();
        List<CouponCredit> coupons = couponCreditRepository.findByBeneficiaryIdOrderByCreatedAtDesc(professionalId).stream()
                .filter(c -> c.getPaidAt() == null).toList();
        List<UUID> campaignIds = new ArrayList<>();
        referral.forEach(c -> campaignIds.add(c.getCampaignId()));
        coupons.forEach(c -> campaignIds.add(c.getCampaignId()));
        Map<UUID, Campaign> campaigns = campaigns(campaignIds);
        List<Pending> receive = new ArrayList<>();
        for (ReferralCredit c : referral) {
            boolean locked = c.getReleasedAt() == null;
            receive.add(new Pending(PendingType.BONUS, Origin.BONUS, Direction.IN, c.getAmount(), locked ? "LOCKED" : "TO_PAY",
                    name(campaigns, c.getCampaignId()), c.getAttendanceId(), c.getCreatedAt(),
                    locked ? null : payoutWednesday(c.getCreatedAt())));
        }
        for (CouponCredit c : coupons) {
            receive.add(new Pending(PendingType.COUPON_REFUND, Origin.SERVICE, Direction.IN, c.getAmount(), "TO_PAY",
                    name(campaigns, c.getCampaignId()), c.getAttendanceId(), c.getCreatedAt(), payoutWednesday(c.getCreatedAt())));
        }
        receive.sort(Comparator.comparing(Pending::createdAt, Comparator.nullsLast(Comparator.naturalOrder())));
        List<Pending> all = new ArrayList<>(receive);
        BigDecimal openDebt = debtRepository.sumOpen(professionalId, false);
        if (openDebt != null && openDebt.signum() > 0) {
            OffsetDateTime since = debtRepository.findByProfessionalIdOrderByCreatedAtDesc(professionalId).stream()
                    .filter(d -> !d.isSimulated() && d.getStatus() == DebtStatus.OPEN)
                    .map(ProfessionalDebt::getCreatedAt).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            all.add(new Pending(PendingType.DEBT, Origin.SERVICE, Direction.OUT, openDebt, "OPEN", null, null, since, null));
        }
        return all;
    }

    private static String name(Map<UUID, Campaign> campaigns, UUID id) {
        Campaign c = campaigns.get(id);
        return c == null ? null : c.getName();
    }
}
