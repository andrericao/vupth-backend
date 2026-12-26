package com.ospaulos.vupth.domain.report.service.impl;

import com.ospaulos.vupth.api.report.dto.response.EstablishmentReportResponse;
import com.ospaulos.vupth.api.report.dto.response.ProfessionalReportResponse;
import com.ospaulos.vupth.api.report.dto.response.ReportParcels;
import com.ospaulos.vupth.api.report.dto.response.WorkdayResponse;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.model.ProfessionalShift;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalShiftRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.report.service.ReportService;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@AllArgsConstructor
@Transactional(readOnly = true)
public class ReportServiceImpl implements ReportService {

    private static final OffsetDateTime DEFAULT_FROM =
            OffsetDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime DEFAULT_TO =
            OffsetDateTime.of(2100, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private final AttendanceRepository attendanceRepository;
    private final EstablishmentRepository establishmentRepository;
    private final ProfessionalRepository professionalRepository;
    private final ProfessionalShiftRepository shiftRepository;
    private final com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository debtRepository;
    private final com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository couponCreditRepository;
    private final com.ospaulos.vupth.domain.client.service.ClientPenaltyService clientPenaltyService;
    private final com.ospaulos.vupth.infrastructure.config.PaymentMode paymentMode;

    /** chave-profissional-paga-taxa; opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.feature.ProfessionalFeeService feeService;

    /** campanha-no-corte (DEC-202): o nome da campanha de cada corte; opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.campaign.repository.CampaignRepository campaignRepository;

    @Override
    public EstablishmentReportResponse getEstablishmentReport(
            UUID userId, UUID establishmentId, LocalDate dateFrom, LocalDate dateTo) {

        log.info("[Report] establishment report — user={} establishment={} from={} to={}",
                userId, establishmentId, dateFrom, dateTo);

        Establishment establishment = establishmentRepository.findById(establishmentId)
                .orElseThrow(() -> new EstablishmentNotFoundException(establishmentId));

        if (establishment.getOwner() == null || !establishment.getOwner().getId().equals(userId)) {
            throw new EstablishmentAccessDeniedException(
                    "You can only view reports from your own establishment.");
        }

        List<Attendance> finished = attendanceRepository.findFinishedByEstablishmentBetween(
                establishmentId, from(dateFrom, establishment.zone()), to(dateTo, establishment.zone()));

        // Breakdown por profissional — agregado uma vez, ordenado por receita desc.
        Map<UUID, EstablishmentReportResponse.ProfessionalRevenue> byProfessional = new LinkedHashMap<>();
        Map<UUID, Boolean> feesActive = new java.util.HashMap<>();
        for (Attendance a : finished) {
            Professional p = a.getProfessional();
            UUID pid = p.getId();
            var current = byProfessional.get(pid);
            BigDecimal revenue = (current != null ? current.revenue() : BigDecimal.ZERO).add(a.getTotalValue());
            long count = (current != null ? current.attendances() : 0L) + 1;
            BigDecimal entitled = entitled(a, feesActive);
            BigDecimal net = (current != null ? current.netRevenue() : BigDecimal.ZERO)
                    .add(entitled != null ? entitled : BigDecimal.ZERO);
            byProfessional.put(pid,
                    new EstablishmentReportResponse.ProfessionalRevenue(pid, p.getName(), revenue, count, net));
        }

        List<EstablishmentReportResponse.ProfessionalRevenue> professionals = byProfessional.values().stream()
                .sorted(Comparator.comparing(EstablishmentReportResponse.ProfessionalRevenue::revenue).reversed())
                .toList();

        String topProfessional = byProfessional.values().stream()
                .max(Comparator.comparingLong(EstablishmentReportResponse.ProfessionalRevenue::attendances))
                .map(EstablishmentReportResponse.ProfessionalRevenue::name)
                .orElse(null);

        return new EstablishmentReportResponse(
                finished.size(),
                totalRevenue(finished),
                avgDuration(finished),
                topService(finished),
                topProfessional,
                professionals,
                netRevenue(finished),
                withoutSplit(finished),
                workdays(shiftRepository
                        .findByEstablishmentIdAndStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtAsc(
                                establishmentId, from(dateFrom, establishment.zone()), to(dateTo, establishment.zone())),
                        establishment.zone()),
                reasons(attendanceRepository.findNotRealizedByEstablishmentsBetween(
                        List.of(establishmentId), from(dateFrom, establishment.zone()), to(dateTo, establishment.zone()))),
                attendanceRepository.findFinishedLateByEstablishmentsBetween(
                        List.of(establishmentId), from(dateFrom, establishment.zone()), to(dateTo, establishment.zone())).size());
    }

    @Override
    public ProfessionalReportResponse getProfessionalReport(
            UUID userId, LocalDate dateFrom, LocalDate dateTo) {

        log.info("[Report] professional report — professional={} from={} to={}", userId, dateFrom, dateTo);

        Professional professional = professionalRepository.findByIdWithBaseUser(userId)
                .orElseThrow(() -> new ProfessionalNotFoundException(userId));

        long t0 = System.nanoTime();
        List<Attendance> finished = attendanceRepository.findFinishedByProfessionalBetween(
                professional.getId(), from(dateFrom, professional.zone()), to(dateTo, professional.zone()));
        long t1 = System.nanoTime();

        Receipts receipts = receipts(finished);
        // historico-relatorios-lento (08/11): a medida vai ao log do Render
        log.info("[Perf] relatorio profissional cortes={} — consulta {} ms, contas {} ms", finished.size(),
                (t1 - t0) / 1_000_000, (System.nanoTime() - t1) / 1_000_000);
        return new ProfessionalReportResponse(
                finished.size(),
                totalRevenue(finished),
                avgDuration(finished),
                topService(finished),
                receipts.receives(),
                withoutSplit(finished),
                workdays(shiftRepository
                        .findByProfessionalIdAndStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtAsc(
                                professional.getId(), from(dateFrom, professional.zone()), to(dateTo, professional.zone())),
                        professional.zone()),
                paymentPending(finished).size(),
                totalRevenue(paymentPending(finished)),
                reasons(attendanceRepository.findNotRealizedByProfessionalBetween(
                        professional.getId(), from(dateFrom, professional.zone()), to(dateTo, professional.zone()))),
                attendanceRepository.findFinishedLateByProfessionalBetween(
                        professional.getId(), from(dateFrom, professional.zone()), to(dateTo, professional.zone())).size(),
                receivedTotal(receipts.cuts()), receipts.fees(), receipts.debt(), receipts.simulatedDebt(), receipts.cuts(),
                receipts.toReceive(), receipts.toPay(), receipts.toReceive().subtract(receipts.toPay()),
                ReportParcels.sum(receipts.cuts().stream().map(ProfessionalReportResponse.Cut::parcels).toList()),
                ReportParcels.sum(receipts.cuts().stream().filter(ProfessionalReportResponse.Cut::received)
                        .map(ProfessionalReportResponse.Cut::parcels).toList()),
                debtSide(receipts.cuts(), 1), debtSide(receipts.cuts(), -1));
    }

    /** {@code side} 1: a divida dos cortes por fora; -1: o abatido (negativo em pending_debt), devolvido positivo. */
    private static BigDecimal debtSide(List<ProfessionalReportResponse.Cut> cuts, int side) {
        return cuts.stream().map(ProfessionalReportResponse.Cut::pendingDebt).filter(d -> d.signum() == side).map(BigDecimal::abs)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** DEC-531: a parte do profissional nos cortes que contam como recebidos. */
    private static BigDecimal receivedTotal(List<ProfessionalReportResponse.Cut> cuts) {
        return cuts.stream().filter(ProfessionalReportResponse.Cut::received).map(ProfessionalReportResponse.Cut::receives)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private record Receipts(BigDecimal receives, BigDecimal fees, BigDecimal debt, BigDecimal simulatedDebt,
                            List<ProfessionalReportResponse.Cut> cuts, BigDecimal toReceive, BigDecimal toPay) {
    }

    /** O que entra por corte e no periodo: recebe, taxas e a divida por fora (so a real aberta; a simulada a parte). */
    private Receipts receipts(List<Attendance> finished) {
        Map<UUID, List<com.ospaulos.vupth.domain.debt.model.ProfessionalDebt>> debts = finished.isEmpty() ? Map.of()
                : debtRepository.findByAttendanceIdIn(finished.stream().map(Attendance::getId).toList()).stream()
                .filter(d -> d.getStatus() == com.ospaulos.vupth.domain.debt.model.DebtStatus.OPEN)
                .collect(Collectors.groupingBy(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt::getAttendanceId));
        Map<UUID, List<com.ospaulos.vupth.api.client.dto.response.PenaltyChargeResponse>> penalties = finished.isEmpty() ? Map.of()
                : clientPenaltyService.chargedTo(finished.stream().map(Attendance::getId).toList());
        var feeTable = feeService == null ? null : feeService.gatewayTable();
        Map<UUID, Boolean> feesActive = new java.util.HashMap<>();
        Map<UUID, String> campaignNames = com.ospaulos.vupth.domain.campaign.service.CampaignCut.names(campaignRepository, finished);
        List<ProfessionalReportResponse.Cut> cuts = finished.stream().map(a -> {
            BigDecimal penalty = penalties.getOrDefault(a.getId(), List.of()).stream()
                    .map(com.ospaulos.vupth.api.client.dto.response.PenaltyChargeResponse::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            List<com.ospaulos.vupth.domain.debt.model.ProfessionalDebt> mine = debts.getOrDefault(a.getId(), List.of());
            BigDecimal real = mine.stream().filter(d -> !d.isSimulated()).map(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal simulated = mine.stream().filter(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt::isSimulated)
                    .map(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal fees = a.getProReceives() == null ? null
                    : (a.getIntermediaryFee() != null ? a.getIntermediaryFee() : BigDecimal.ZERO)
                    .add(a.getPlatformFee() != null ? a.getPlatformFee() : BigDecimal.ZERO);
            BigDecimal entitled = entitled(a, feesActive);
            return new ProfessionalReportResponse.Cut(a.getId(), a.getEndTime(), a.getTotalValue(), entitled, fees, real, simulated,
                    com.ospaulos.vupth.domain.payment.DiscountBreakdown.of(a.getTotalValue(), entitled, a.getDiscount(),
                            BigDecimal.ZERO, a.getReceivedAmount()),
                    com.ospaulos.vupth.api.report.dto.response.ValueComposition.forProfessional(a, penalty, paymentMode.splitPix())
                            .withFees(feeService == null || a.getProfessional() == null ? null
                                    : com.ospaulos.vupth.domain.feature.ProfessionalFeeService.fees(a, feeTable,
                                    feesActive.computeIfAbsent(a.getProfessional().getId(), feeService::active))),
                    a.isPaymentDeclared(), a.getPaymentContestedAt() != null,
                    com.ospaulos.vupth.domain.campaign.service.CampaignCut.nameOf(campaignNames, a),
                    com.ospaulos.vupth.domain.campaign.service.CampaignCut.paysProfessional(a),
                    ReportParcels.of(a, penalty, feeService == null || a.getProfessional() == null
                            || feesActive.computeIfAbsent(a.getProfessional().getId(), feeService::active)),
                    a.getEffectivePaymentStatus() == com.ospaulos.vupth.domain.payment.PaymentStatus.PAID,
                    com.ospaulos.vupth.domain.payment.PaymentReceipt.received(a));
        }).toList();
        // DEC-127: "a receber" = o repasse do app ainda nao pago (coupon_credit aberto); "a pagar" = a divida real aberta
        BigDecimal toReceive = finished.isEmpty() ? BigDecimal.ZERO
                : couponCreditRepository.findByAttendanceIdIn(finished.stream().map(Attendance::getId).toList()).stream()
                .filter(c -> c.getPaidAt() == null).map(com.ospaulos.vupth.domain.campaign.model.CouponCredit::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal toPay = cuts.stream().map(ProfessionalReportResponse.Cut::pendingDebt).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Receipts(netRevenue(finished, feesActive), sum(finished, Attendance::getIntermediaryFee).add(sum(finished, Attendance::getPlatformFee)),
                cuts.stream().map(ProfessionalReportResponse.Cut::pendingDebt).reduce(BigDecimal.ZERO, BigDecimal::add),
                cuts.stream().map(ProfessionalReportResponse.Cut::pendingDebtSimulated).reduce(BigDecimal.ZERO, BigDecimal::add), cuts,
                toReceive, toPay);
    }

    @Override
    public com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse getOwnerReport(
            UUID userId, LocalDate dateFrom, LocalDate dateTo, String groupBy,
            java.util.Collection<UUID> establishmentIds) {

        log.info("[Report] owner report — owner={} from={} to={} groupBy={}", userId, dateFrom, dateTo, groupBy);

        List<Establishment> mine = establishmentRepository.findByOwnerId(userId);
        List<Establishment> stores = mine;
        if (establishmentIds != null && !establishmentIds.isEmpty()) {
            Map<UUID, Establishment> byId = mine.stream().collect(Collectors.toMap(Establishment::getId, e -> e));
            for (UUID id : establishmentIds) {
                if (!byId.containsKey(id)) {
                    throw new EstablishmentAccessDeniedException(
                            "You can only view reports from your own establishments.");
                }
            }
            stores = establishmentIds.stream().distinct().map(byId::get).toList();
        }
        if (stores.isEmpty()) {
            var empty = ownerSummary(List.of(), 0, reasons(List.of()), 0);
            return new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse(empty, List.of(), List.of());
        }

        // DEC-519: cada loja conta o periodo no fuso dela; uma consulta por fuso (quase sempre, uma so)
        Map<UUID, java.time.ZoneId> zones = new java.util.HashMap<>();
        Map<java.time.ZoneId, List<UUID>> byZone = new LinkedHashMap<>();
        for (Establishment e : stores) {
            java.time.ZoneId zone = BusinessClock.orDefault(e.zone());
            zones.put(e.getId(), zone);
            byZone.computeIfAbsent(zone, k -> new ArrayList<>()).add(e.getId());
        }
        List<Attendance> finished = perZone(byZone, (ids, zone) ->
                attendanceRepository.findFinishedByEstablishmentsBetween(ids, from(dateFrom, zone), to(dateTo, zone)));
        List<Object[]> cancelled = perZone(byZone, (ids, zone) ->
                attendanceRepository.findCancelledTimesByEstablishmentsBetween(ids, from(dateFrom, zone), to(dateTo, zone)));

        List<Object[]> notRealized = perZone(byZone, (ids, zone) ->
                attendanceRepository.findNotRealizedByEstablishmentsBetween(ids, from(dateFrom, zone), to(dateTo, zone)));
        List<Object[]> finishedLate = perZone(byZone, (ids, zone) ->
                attendanceRepository.findFinishedLateByEstablishmentsBetween(ids, from(dateFrom, zone), to(dateTo, zone)));

        var storeBlocks = stores.stream().map(e -> new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.Store(
                e.getId(), e.getName(),
                ownerSummary(
                        finished.stream().filter(a -> a.getEstablishment().getId().equals(e.getId())).toList(),
                        cancelled.stream().filter(c -> c[0].equals(e.getId())).count(),
                        reasons(notRealized.stream().filter(x -> x[0].equals(e.getId())).toList()),
                        finishedLate.stream().filter(x -> x[0].equals(e.getId())).count()))).toList();

        // A serie: o periodo e contado no dia da loja; so entram os periodos com atendimento.
        Map<LocalDate, List<Attendance>> finishedByPeriod = new TreeMap<>(finished.stream()
                .collect(Collectors.groupingBy(a -> periodStart(BusinessClock.dateAt(a.getScheduledTime(), zones.get(a.getEstablishment().getId())), groupBy))));
        Map<LocalDate, Long> cancelledByPeriod = cancelled.stream().collect(Collectors.groupingBy(
                c -> periodStart(BusinessClock.dateAt((OffsetDateTime) c[1], zones.get(c[0])), groupBy), Collectors.counting()));
        Map<LocalDate, List<Object[]>> notRealizedByPeriod = notRealized.stream().collect(Collectors.groupingBy(
                x -> periodStart(BusinessClock.dateAt((OffsetDateTime) x[1], zones.get(x[0])), groupBy)));
        Map<LocalDate, Long> finishedLateByPeriod = finishedLate.stream().collect(Collectors.groupingBy(
                x -> periodStart(BusinessClock.dateAt((OffsetDateTime) x[1], zones.get(x[0])), groupBy), Collectors.counting()));
        java.util.Set<LocalDate> periods = new java.util.TreeSet<>(finishedByPeriod.keySet());
        periods.addAll(cancelledByPeriod.keySet());
        periods.addAll(notRealizedByPeriod.keySet());
        periods.addAll(finishedLateByPeriod.keySet());
        var series = periods.stream().map(day -> new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.Period(
                day, ownerSummary(finishedByPeriod.getOrDefault(day, List.of()),
                cancelledByPeriod.getOrDefault(day, 0L),
                reasons(notRealizedByPeriod.getOrDefault(day, List.of())),
                finishedLateByPeriod.getOrDefault(day, 0L)))).toList();

        return new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse(
                ownerSummary(finished, cancelled.size(), reasons(notRealized), finishedLate.size()), storeBlocks, series);
    }

    private static <T> List<T> perZone(Map<java.time.ZoneId, List<UUID>> byZone,
                                       java.util.function.BiFunction<List<UUID>, java.time.ZoneId, List<T>> query) {
        List<T> all = new ArrayList<>();
        byZone.forEach((zone, ids) -> all.addAll(query.apply(ids, zone)));
        return all;
    }

    private com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.Summary ownerSummary(
            List<Attendance> finished, long cancelled,
            com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.NotRealized notRealized, long finishedLate) {
        return new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.Summary(
                finished.size(), cancelled, totalRevenue(finished), netRevenue(finished),
                sum(finished, Attendance::getIntermediaryFee), sum(finished, Attendance::getPlatformFee), notRealized, finishedLate);
    }

    /**
     * Conta os atendimentos que nao aconteceram ({@code [loja, quando, status, removidos por atraso]}) pelos tres motivos
     * (DEC-83): CANCELLED = o cliente cancelou; REMOVED = o profissional removeu, ou, com o NO_SHOW do atendimento,
     * removido por atraso. Nunca o valor.
     */
    private com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.NotRealized reasons(List<Object[]> rows) {
        long cancelled = rows.stream().filter(x -> x[2].toString().equals("CANCELLED")).count();
        long late = rows.stream().filter(x -> x[2].toString().equals("REMOVED") && ((Number) x[3]).longValue() > 0).count();
        long removed = rows.stream().filter(x -> x[2].toString().equals("REMOVED") && ((Number) x[3]).longValue() == 0).count();
        return new com.ospaulos.vupth.api.report.dto.response.OwnerReportResponse.NotRealized(cancelled, removed, late);
    }

    private BigDecimal sum(List<Attendance> attendances, java.util.function.Function<Attendance, BigDecimal> field) {
        return attendances.stream().map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** O primeiro dia do periodo: o proprio dia, a segunda da semana ou o dia 1 do mes. */
    static LocalDate periodStart(LocalDate day, String groupBy) {
        if ("week".equalsIgnoreCase(groupBy)) {
            return day.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        }
        if ("month".equalsIgnoreCase(groupBy)) {
            return day.withDayOfMonth(1);
        }
        return day;
    }

    /** Os finalizados que o cliente ainda deve (DEC-531): o "nao recebi" e o Pix do app nao pago. */
    private List<Attendance> paymentPending(List<Attendance> attendances) {
        return attendances.stream()
                .filter(com.ospaulos.vupth.domain.payment.PaymentReceipt::owedByClient)
                .toList();
    }

    // ─────────────────────────────────────────────────────────────
    // AGGREGATION HELPERS
    // ─────────────────────────────────────────────────────────────

    // O "dia" do relatorio e o dia da LOJA, nao o dia UTC (backlog #33, residuo do BUG2b): com
    // atStartOfDay().atOffset(UTC) o dia comecava as 21h da vespera em America/Sao_Paulo, e o
    // atendimento das 22h aparecia no relatorio do dia seguinte.
    private OffsetDateTime from(LocalDate dateFrom, java.time.ZoneId zone) {
        return dateFrom != null ? BusinessClock.startOfDay(dateFrom, zone) : DEFAULT_FROM;
    }

    private OffsetDateTime to(LocalDate dateTo, java.time.ZoneId zone) {
        // dateTo inclusivo no dia: vira o inicio do dia seguinte (limite exclusivo).
        return dateTo != null ? BusinessClock.endOfDayExclusive(dateTo, zone) : DEFAULT_TO;
    }

    private BigDecimal totalRevenue(List<Attendance> attendances) {
        return attendances.stream()
                .map(Attendance::getTotalValue)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal netRevenue(List<Attendance> attendances) {
        return netRevenue(attendances, new java.util.HashMap<>());
    }

    /** A chave de cada profissional e lida uma vez por request (cada leitura sao 2 idas ao banco). */
    private BigDecimal netRevenue(List<Attendance> attendances, Map<UUID, Boolean> feesActive) {
        return attendances.stream()
                .map(a -> entitled(a, feesActive))
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** campos-seguem-a-chave (DEC-186): o que o profissional recebe pelo corte; {@code feesActive} guarda a chave de cada um. */
    private BigDecimal entitled(Attendance a, Map<UUID, Boolean> feesActive) {
        if (feeService == null || a.getProfessional() == null) {
            return a.getProReceives();
        }
        return com.ospaulos.vupth.domain.feature.ProfessionalFeeService.entitled(a,
                feesActive.computeIfAbsent(a.getProfessional().getId(), feeService::active));
    }

    private long withoutSplit(List<Attendance> attendances) {
        return attendances.stream().filter(a -> a.getProReceives() == null).count();
    }

    private double avgDuration(List<Attendance> attendances) {
        return attendances.stream()
                .map(Attendance::getDurationInMinutes)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .average()
                .orElse(0.0);
    }

    /** ServiceItemType mais frequente entre todos os serviceItems dos atendimentos. */
    private String topService(List<Attendance> attendances) {
        Map<String, Long> counts = attendances.stream()
                .flatMap(a -> a.getServiceItems().stream())
                .map(ServiceItem::getServiceItemType)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Enum::name, Collectors.counting()));

        return counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    /**
     * Expediente por dia (Partner S4): os turnos agrupados pelo dia da loja em que comecaram. O fim
     * fica nulo enquanto algum turno do dia segue aberto, e os minutos sao a uniao dos turnos — dois
     * profissionais juntos das 9h as 10h contam 60 minutos de loja aberta, nao 120.
     */
    private List<WorkdayResponse> workdays(List<ProfessionalShift> shifts, java.time.ZoneId zone) {
        OffsetDateTime now = OffsetDateTime.now();
        Map<LocalDate, List<ProfessionalShift>> byDay = new TreeMap<>();
        for (ProfessionalShift shift : shifts) {
            byDay.computeIfAbsent(BusinessClock.dateAt(shift.getStartedAt(), zone), d -> new ArrayList<>()).add(shift);
        }

        List<WorkdayResponse> workdays = new ArrayList<>();
        byDay.forEach((date, dayShifts) -> {
            OffsetDateTime start = dayShifts.get(0).getStartedAt();
            boolean ongoing = dayShifts.stream().anyMatch(ProfessionalShift::isOpen);
            OffsetDateTime end = ongoing ? null : dayShifts.stream()
                    .map(ProfessionalShift::getEndedAt)
                    .max(Comparator.naturalOrder())
                    .orElse(null);
            workdays.add(new WorkdayResponse(date, start, end, unionMinutes(dayShifts, now)));
        });
        return workdays;
    }

    /** Minutos cobertos por pelo menos um turno (os turnos chegam em ordem de inicio). */
    private long unionMinutes(List<ProfessionalShift> shifts, OffsetDateTime now) {
        long minutes = 0;
        OffsetDateTime coveredUntil = null;
        for (ProfessionalShift shift : shifts) {
            OffsetDateTime start = shift.getStartedAt();
            OffsetDateTime end = shift.getEndedAt() != null ? shift.getEndedAt() : now;
            if (coveredUntil != null && start.isBefore(coveredUntil)) {
                start = coveredUntil;
            }
            if (end.isAfter(start)) {
                minutes += Duration.between(start, end).toMinutes();
                coveredUntil = end;
            }
        }
        return minutes;
    }
}
