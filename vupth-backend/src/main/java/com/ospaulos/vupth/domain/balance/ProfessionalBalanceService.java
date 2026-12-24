package com.ospaulos.vupth.domain.balance;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.model.CampaignType;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.debt.service.ProfessionalDebtService;
import com.ospaulos.vupth.domain.referral.model.ProfessionalPayment;
import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.repository.ProfessionalPaymentRepository;
import com.ospaulos.vupth.domain.referral.repository.ReferralCreditRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.config.PaymentMode;
import com.fasterxml.jackson.annotation.JsonInclude;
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
 * saldo-com-filtro (BAK-13, DEC-389/399/400/403/404/409/410/411): o saldo do profissional em duas abas, Saldo e Balanco, lido do que
 * ja existe (sem tabela nova).
 *
 * <p><b>Saldo</b> (o que ele recebeu): o extrato do periodo, com filtro de origem. Servicos: o corte, com as partes do que o cliente
 * pagou (pelo app, entra o split ja sem o abatimento; por fora, entra tudo o que ele recebeu, e a parte do app vai para a divida), o
 * reembolso do cupom pago pelo app (DEC-400: e servico) e o acerto da divida. Bonificacao: o pagamento da campanha por link e o
 * estorno dele.</p>
 *
 * <p><b>Balanco</b> (nao segue o periodo): a receber (bonificacao travada ou a pagar e reembolso de cupom em aberto, com a quarta do
 * pagamento, DEC-404, e o atendimento que o cliente ainda deve, DEC-531) e a pagar (a divida real em aberto).</p>
 */
@Service
@RequiredArgsConstructor
public class ProfessionalBalanceService {

    public enum Origin { SERVICE, BONUS }

    public enum Direction { IN, OUT }

    public enum Type { CUT, COUPON_REFUND, COUPON_REFUND_REVERSAL, DEBT_SETTLED, BONUS, BONUS_REVERSAL, SPLIT_CANCELED }

    /** De quem e cada parte do que o cliente pagou (DEC-410). */
    public enum Owner { PROFESSIONAL, APP }

    public enum PartType { SERVICE, APP_FEE, PENALTY, DEBT_ABATEMENT }

    /** Uma parte do que o cliente pagou; {@code amount} sempre positivo. As partes somam o {@code paid_amount} da linha. */
    public record Part(
            @JsonProperty("type") PartType type,
            @JsonProperty("owner") Owner owner,
            @JsonProperty("amount") BigDecimal amount) {
    }

    /** {@code ATTENDANCE}: o atendimento concluido que o cliente ainda nao pagou; quem deve e o cliente, nao o app (DEC-531). */
    public enum PendingType { BONUS, COUPON_REFUND, DEBT, ATTENDANCE }

    private final AttendanceRepository attendanceRepository;
    private final ProfessionalDebtRepository debtRepository;
    private final ProfessionalPaymentRepository paymentRepository;
    private final CampaignRepository campaignRepository;
    private final ReferralCreditRepository referralCreditRepository;
    private final CouponCreditRepository couponCreditRepository;
    private final ClientPenaltyEventRepository penaltyRepository;
    private final PaymentMode paymentMode;
    private final com.ospaulos.vupth.infrastructure.asaas.AsaasEventRepository asaasEvents;

    /** O aviso do Asaas de que o split foi cancelado depois (DEC-415); o webhook o guarda como todos. */
    public static final String SPLIT_CANCELLED_EVENT = "PAYMENT_SPLIT_CANCELLED";
    public static final String SPLIT_CANCELLED_REASON = "cancelada pelo próprio Asaas";

    /**
     * Uma linha do extrato. {@code amount} sempre positivo; a direcao diz se entra ou sai. So o corte traz {@code paid_outside},
     * {@code paid_amount} (o que o cliente pagou), {@code discount} (se houve cupom) e {@code parts}. So a saida
     * {@code SPLIT_CANCELED} traz {@code reason}, o texto a mostrar.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(
            @JsonProperty("date") OffsetDateTime date,
            @JsonProperty("origin") Origin origin,
            @JsonProperty("type") Type type,
            @JsonProperty("direction") Direction direction,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("title") String title,
            @JsonProperty("client_first_name") String clientFirstName,
            @JsonProperty("campaign_name") String campaignName,
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("paid_outside") Boolean paidOutside,
            @JsonProperty("paid_amount") BigDecimal paidAmount,
            @JsonProperty("discount") BigDecimal discount,
            @JsonProperty("parts") List<Part> parts,
            @JsonProperty("reason") String reason) {

        /** DEC-479: a parte do profissional no que o cliente pagou, ja somada; so o corte tem partes. */
        @JsonProperty("professional_amount")
        public BigDecimal professionalAmount() {
            return partsOf(Owner.PROFESSIONAL);
        }

        /** DEC-479: a parte do app, ja somada; com a do profissional, da o {@code paid_amount}. */
        @JsonProperty("app_amount")
        public BigDecimal appAmount() {
            return partsOf(Owner.APP);
        }

        private BigDecimal partsOf(Owner owner) {
            return parts == null ? null : parts.stream().filter(p -> p.owner() == owner).map(Part::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        Line(OffsetDateTime date, Origin origin, Type type, Direction direction, BigDecimal amount, String campaignName) {
            this(date, origin, type, direction, amount, null, null, campaignName, null, null, null, null, null, null);
        }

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
            @JsonProperty("expected_on") LocalDate expectedOn,
            @JsonProperty("client_first_name") String clientFirstName) {

        Pending(PendingType type, Origin origin, Direction direction, BigDecimal amount, String status, String campaignName,
                UUID attendanceId, OffsetDateTime createdAt, LocalDate expectedOn) {
            this(type, origin, direction, amount, status, campaignName, attendanceId, createdAt, expectedOn, null);
        }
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
            @JsonProperty("pending") List<Pending> pending,
            // totais-de-dinheiro-prontos (DEC-479): o a receber por origem, o total de cada uma (recebido no periodo + a receber de
            // hoje) e o liquido do Balanco (a receber - a pagar)
            @JsonProperty("services_to_receive") BigDecimal servicesToReceive,
            @JsonProperty("bonus_to_receive") BigDecimal bonusToReceive,
            @JsonProperty("services_total") BigDecimal servicesTotal,
            @JsonProperty("bonus_total") BigDecimal bonusTotal,
            @JsonProperty("net") BigDecimal net) {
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
    public record Period(LocalDate from, LocalDate to, java.time.ZoneId zone) {
        /** No fuso da operacao (bonificacao: campanha e pagamento do app). */
        public static Period of(LocalDate from, LocalDate to) {
            return of(from, to, null);
        }

        public static Period of(LocalDate from, LocalDate to, java.time.ZoneId zone) {
            LocalDate today = BusinessClock.today(zone);
            LocalDate start = from != null ? from : (to != null ? to.withDayOfMonth(1) : today.withDayOfMonth(1));
            LocalDate end = to != null ? to : (from != null ? from.with(TemporalAdjusters.lastDayOfMonth()) : today.with(TemporalAdjusters.lastDayOfMonth()));
            return start.isAfter(end) ? new Period(end, start, zone) : new Period(start, end, zone);
        }

        OffsetDateTime fromAt() {
            return BusinessClock.at(from, LocalTime.MIDNIGHT, zone);
        }

        OffsetDateTime toAt() {
            return BusinessClock.at(to.plusDays(1), LocalTime.MIDNIGHT, zone);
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

    /** O fuso da loja (DEC-519): o extrato e o relatorio contam o mesmo dia. Opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository professionalRepository;

    private java.time.ZoneId zoneOf(UUID professionalId) {
        return professionalRepository == null ? null : professionalRepository.findById(professionalId)
                .map(com.ospaulos.vupth.domain.professional.model.Professional::zone).orElse(null);
    }

    @Transactional(readOnly = true)
    public Balance balance(UUID professionalId, LocalDate from, LocalDate to, Origin origin) {
        Period period = Period.of(from, to, zoneOf(professionalId));
        List<Line> lines = lines(professionalId, period);
        BigDecimal services = sum(lines, Origin.SERVICE);
        BigDecimal bonus = sum(lines, Origin.BONUS);
        BigDecimal balance = origin == null ? services.add(bonus) : (origin == Origin.SERVICE ? services : bonus);
        List<Pending> pending = pending(professionalId);
        BigDecimal servicesToReceive = toReceive(pending, Origin.SERVICE);
        BigDecimal bonusToReceive = toReceive(pending, Origin.BONUS);
        BigDecimal toReceive = servicesToReceive.add(bonusToReceive);
        BigDecimal toPay = pending.stream().filter(p -> p.direction() == Direction.OUT).map(Pending::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Balance(period.from(), period.to(), origin, balance, services, bonus, toReceive, toPay, pending.size(), pending,
                servicesToReceive, bonusToReceive, services.add(servicesToReceive), bonus.add(bonusToReceive), toReceive.subtract(toPay));
    }

    private static BigDecimal toReceive(List<Pending> pending, Origin origin) {
        return pending.stream().filter(p -> p.direction() == Direction.IN && p.origin() == origin).map(Pending::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional(readOnly = true)
    public Statement statement(UUID professionalId, LocalDate from, LocalDate to, Origin origin, Integer page, Integer size) {
        Period period = Period.of(from, to, zoneOf(professionalId));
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
        lines.addAll(canceledSplits(professionalId, period, debts));
        lines.addAll(debtLines(debts, period));
        lines.addAll(paymentLines(professionalId, period));
        lines.sort(Comparator.comparing(Line::date, Comparator.nullsLast(Comparator.reverseOrder())));
        return lines;
    }

    /**
     * O corte recebido no periodo (pelo fim do atendimento), com as partes do que o cliente pagou. O nao recebido (DEC-531) e o estornado
     * ficam de fora, e tambem a cobranca do Asaas sem split: o dinheiro nao chegou ao profissional.
     */
    private List<Line> cuts(UUID professionalId, Period period, List<ProfessionalDebt> debts) {
        // a consulta e pelo horario marcado: um dia de folga de cada lado, e o fim do atendimento decide
        List<Attendance> finished = attendanceRepository.findFinishedByProfessionalBetween(professionalId,
                        period.fromAt().minusDays(1), period.toAt().plusDays(1)).stream()
                .filter(a -> period.contains(endOf(a)))
                .filter(ProfessionalBalanceService::settled)
                .toList();
        if (finished.isEmpty()) {
            return List.of();
        }
        Map<UUID, BigDecimal> owed = byAttendance(debts, DebtOrigin.PAID_OUTSIDE);
        Map<UUID, BigDecimal> abated = byAttendance(debts, DebtOrigin.ABATEMENT);
        Map<UUID, BigDecimal> fines = finesOf(finished);
        List<Line> lines = new ArrayList<>();
        for (Attendance a : finished) {
            BigDecimal fine = fines.getOrDefault(a.getId(), BigDecimal.ZERO);
            boolean outside = !ProfessionalDebtService.paidViaGateway(a);
            List<Part> parts = outside ? outsideParts(a, fine, owed.getOrDefault(a.getId(), BigDecimal.ZERO))
                    : gatewayParts(a, fine, abated.getOrDefault(a.getId(), BigDecimal.ZERO).abs());
            if (parts.isEmpty()) {
                continue;
            }
            BigDecimal paid = parts.stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal mine = parts.stream().filter(p -> p.owner() == Owner.PROFESSIONAL).map(Part::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal discount = a.getDiscount() != null && a.getDiscount().signum() > 0 ? a.getDiscount() : null;
            lines.add(new Line(endOf(a), Origin.SERVICE, Type.CUT, Direction.IN, outside ? paid : mine, serviceTitle(a),
                    a.getClient() != null ? a.getClient().getFirstName() : a.getGuestName(), null, a.getId(), outside, paid, discount,
                    parts, null));
        }
        return lines;
    }

    /** O corte vale no extrato: concluido conta como recebido, salvo o "nao recebi" e o Pix do app nao pago (DEC-531). */
    private static boolean settled(Attendance a) {
        return com.ospaulos.vupth.domain.payment.PaymentReceipt.received(a);
    }

    /**
     * extrato-split-cancelado (DEC-415): o Asaas cancelou o split depois. O corte continua no extrato, com as partes de sempre, e no dia
     * do aviso sai o que tinha entrado para o profissional (o split ja sem o abatimento). Uma saida por corte, mesmo com aviso repetido.
     */
    private List<Line> canceledSplits(UUID professionalId, Period period, List<ProfessionalDebt> debts) {
        Map<UUID, com.ospaulos.vupth.infrastructure.asaas.AsaasEvent> byAttendance = new HashMap<>();
        asaasEvents.findByEventAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(SPLIT_CANCELLED_EVENT,
                period.fromAt(), period.toAt()).forEach(e -> {
            UUID id = uuid(e.getExternalReference());
            if (id != null) {
                byAttendance.putIfAbsent(id, e);
            }
        });
        if (byAttendance.isEmpty()) {
            return List.of();
        }
        Map<UUID, BigDecimal> abated = byAttendance(debts, DebtOrigin.ABATEMENT);
        List<Line> lines = new ArrayList<>();
        for (Attendance a : attendanceRepository.findAllById(byAttendance.keySet())) {
            var event = byAttendance.get(a.getId());
            if (a.getProfessional() == null || !professionalId.equals(a.getProfessional().getId())
                    || a.getStatus() != com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED || !settled(a)
                    || !ProfessionalDebtService.paidViaGateway(a) || a.getAsaasSplitAmount() == null
                    || !Objects.equals(a.getAsaasPaymentId(), event.getPaymentId())) {
                continue;
            }
            BigDecimal out = a.getAsaasSplitAmount().subtract(abated.getOrDefault(a.getId(), BigDecimal.ZERO).abs());
            if (out.signum() > 0) {
                lines.add(new Line(event.getReceivedAt(), Origin.SERVICE, Type.SPLIT_CANCELED, Direction.OUT, out, serviceTitle(a),
                        a.getClient() != null ? a.getClient().getFirstName() : a.getGuestName(), null, a.getId(), null, null, null, null,
                        SPLIT_CANCELLED_REASON));
            }
        }
        return lines;
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException notAnAttendance) {
            return null; // cobranca de teste do ADMIN, sem atendimento
        }
    }

    private static OffsetDateTime endOf(Attendance a) {
        return a.getEndTime() != null ? a.getEndTime() : a.getScheduledTime();
    }

    private static Map<UUID, BigDecimal> byAttendance(List<ProfessionalDebt> debts, DebtOrigin origin) {
        Map<UUID, BigDecimal> sums = new HashMap<>();
        debts.stream().filter(d -> d.getOrigin() == origin && d.getStatus() != DebtStatus.WAIVED)
                .forEach(d -> sums.merge(d.getAttendanceId(), d.getAmount(), BigDecimal::add));
        return sums;
    }

    /**
     * Pelo app: o profissional recebe o split menos o abatimento, e o resto do pago e do app: primeiro a taxa do corte, depois a multa.
     * Com cupom e multa, a multa cobre parte do desconto (pagou 27,90, split 25,91): sobra so 1,99 para o app. Sem split, nada chegou ao
     * profissional: sem linha.
     */
    private static List<Part> gatewayParts(Attendance a, BigDecimal fine, BigDecimal abated) {
        BigDecimal split = a.getAsaasSplitAmount();
        if (split == null || split.signum() <= 0) {
            return List.of();
        }
        BigDecimal ofApp = a.getAmountDue().add(fine).subtract(split).max(BigDecimal.ZERO);
        BigDecimal entitled = a.getProReceives() == null ? split : a.getProReceives().add(a.getFitInProfessionalShare());
        BigDecimal fee = a.getTotalValue().add(a.getFitInExtra()).subtract(entitled).max(BigDecimal.ZERO);
        BigDecimal penalty = ofApp.subtract(fee).max(BigDecimal.ZERO).min(fine);
        List<Part> parts = new ArrayList<>();
        add(parts, PartType.SERVICE, Owner.PROFESSIONAL, split.subtract(abated));
        add(parts, PartType.APP_FEE, Owner.APP, ofApp.subtract(penalty));
        add(parts, PartType.PENALTY, Owner.APP, penalty);
        add(parts, PartType.DEBT_ABATEMENT, Owner.APP, abated);
        return parts;
    }

    /**
     * Por fora: ele recebeu tudo, com a multa (menos no SPLIT_PIX, em que ela vai em outro Pix, direto ao app). A parte do app e so o que
     * virou divida; sem gateway nada vira divida e tudo e dele (DEC-411). Na divida, primeiro a taxa e depois a multa.
     */
    private List<Part> outsideParts(Attendance a, BigDecimal fine, BigDecimal owed) {
        BigDecimal received = a.getReceivedAmount() != null ? a.getReceivedAmount()
                : a.getAmountDue().add(paymentMode.splitPix() ? BigDecimal.ZERO : fine);
        BigDecimal ofApp = owed.min(received).max(BigDecimal.ZERO);
        BigDecimal entitled = a.getProReceives() == null ? a.getAmountDue() : a.getProReceives().add(a.getFitInProfessionalShare());
        BigDecimal fee = a.getAmountDue().subtract(entitled).max(BigDecimal.ZERO);
        BigDecimal penalty = ofApp.subtract(fee).max(BigDecimal.ZERO).min(fine);
        List<Part> parts = new ArrayList<>();
        add(parts, PartType.SERVICE, Owner.PROFESSIONAL, received.subtract(ofApp));
        add(parts, PartType.APP_FEE, Owner.APP, ofApp.subtract(penalty));
        add(parts, PartType.PENALTY, Owner.APP, penalty);
        return parts;
    }

    private static void add(List<Part> parts, PartType type, Owner owner, BigDecimal amount) {
        if (amount.signum() > 0) {
            parts.add(new Part(type, owner, amount));
        }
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

    /** O acerto da divida, no periodo. O abatimento nao tem linha: e uma parte do corte (DEC-409). */
    private static List<Line> debtLines(List<ProfessionalDebt> debts, Period period) {
        List<Line> lines = new ArrayList<>();
        // o acerto paga a divida aberta inteira de uma vez: uma linha por momento de quitacao, o valor ja descontado dos abatimentos
        Map<OffsetDateTime, BigDecimal> settled = new HashMap<>();
        for (ProfessionalDebt d : debts) {
            if (d.getStatus() == DebtStatus.SETTLED && d.getSettledAt() != null && period.contains(d.getSettledAt())) {
                settled.merge(d.getSettledAt(), d.getAmount(), BigDecimal::add);
            }
        }
        settled.forEach((at, amount) -> {
            if (amount.signum() > 0) {
                lines.add(new Line(at, Origin.SERVICE, Type.DEBT_SETTLED, Direction.OUT, amount, null));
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
                    reversal ? Direction.OUT : Direction.IN, p.getAmount().abs(), c == null ? null : c.getName()));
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

    /** O Balanco, de hoje: o a receber (mais antigo primeiro) e depois o a pagar. */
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
        receive.addAll(owedByClients(professionalId));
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

    /** DEC-531: os concluidos que o cliente ainda deve. Pelo app, a parte dele (o split); por fora, o que o cliente tem a pagar. */
    private List<Pending> owedByClients(UUID professionalId) {
        List<Attendance> owed = attendanceRepository.findOpenPaymentsOfProfessional(professionalId).stream()
                .filter(a -> a.getStatus() == com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED)
                .filter(com.ospaulos.vupth.domain.payment.PaymentReceipt::owedByClient).toList();
        if (owed.isEmpty()) {
            return List.of();
        }
        Map<UUID, BigDecimal> fines = finesOf(owed);
        return owed.stream().map(a -> {
            boolean viaApp = ProfessionalDebtService.paidViaGateway(a) && a.getAsaasSplitAmount() != null;
            boolean notChargedYet = Boolean.TRUE.equals(a.getPaymentViaApp()) && a.getProReceives() != null;
            BigDecimal amount = viaApp ? a.getAsaasSplitAmount() : notChargedYet ? a.getProReceives()
                    : a.getAmountDue().add(paymentMode.splitPix() ? BigDecimal.ZERO : fines.getOrDefault(a.getId(), BigDecimal.ZERO));
            return new Pending(PendingType.ATTENDANCE, Origin.SERVICE, Direction.IN, amount, "CLIENT_OWES", null, a.getId(), endOf(a), null,
                    a.getClient() != null ? a.getClient().getFirstName() : a.getGuestName());
        }).toList();
    }

    private Map<UUID, BigDecimal> finesOf(List<Attendance> cuts) {
        Map<UUID, BigDecimal> fines = new HashMap<>();
        penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(cuts.stream().map(Attendance::getId).toList()).stream()
                .filter(p -> p.getAmount() != null && p.getAmount().signum() > 0)
                .forEach(p -> fines.merge(p.getChargedAttendanceId(), p.getAmount(), BigDecimal::add));
        return fines;
    }

    private static String name(Map<UUID, Campaign> campaigns, UUID id) {
        Campaign c = campaigns.get(id);
        return c == null ? null : c.getName();
    }
}
