package com.ospaulos.vupth.domain.debt.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.payment.PaymentMethod;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.infrastructure.config.AppPix;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Pagamento por fora (divida-por-fora-e-abatimento, DEC-109/115). O Recebi por fora do app (cartao fisico, dinheiro, nota) deixa o
 * profissional devendo ao app o preco menos o que ele recebe — os R$ 2,90 inteiros do corte de R$ 32,90, ja com a taxa do gateway
 * e a sobra. So atendimento real; o de teste nunca gera. Sem o Asaas implantado ninguem deve de verdade: a divida nasce
 * {@code simulated} (so teste) ate o Painel ligar a flag {@link AppSettingService#DEBT_REAL}. O limite de R$ 25 de divida real
 * acumulada so avisa e mostra o Pix de cobranca do app. abatimento-da-divida (DEC-343): num servico pago pelo Asaas, ate R$ 5 da parte
 * do profissional vai para a divida (nunca mais que ela): receberia R$ 30, recebe R$ 25 e a divida cai R$ 5. O abatimento e uma linha
 * negativa (ABATEMENT) do proprio atendimento: PENDING enquanto a cobranca nao e paga, OPEN (conta no saldo) quando e, CANCELED se a
 * cobranca e cancelada, quitada a mao ou estornada.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProfessionalDebtService {

    /** Quanto de abatimento por servico, no maximo (DEC-343, no lugar dos 50% da DEC-115). */
    public static final BigDecimal MAX_ABATEMENT = new BigDecimal("5.00");

    private final ProfessionalDebtRepository repository;
    private final AppSettingService settings;
    private final AppPix appPix;

    /** chave-profissional-paga-taxa; opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.feature.AppFeatureService features;

    /** detalhe-da-divida (DEC-347): os dados do atendimento de cada linha; opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository attendances;

    @Value("${vupth.debt.limit:25.00}")
    private BigDecimal limit = new BigDecimal("25.00");

    /**
     * Uma linha da divida em aberto, com o atendimento dela (detalhe-da-divida, DEC-347): servicos, cliente, data e hora, quanto e
     * como foi pago, a parte do profissional e a taxa do app que foi para a divida; no abatimento, quando o pagamento foi confirmado.
     */
    public record Item(
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("origin") DebtOrigin origin,
            @JsonProperty("status") DebtStatus status,
            @JsonProperty("simulated") boolean simulated,
            @JsonProperty("created_at") OffsetDateTime createdAt,
            @JsonProperty("service_names") List<String> serviceNames,
            @JsonProperty("client_name") String clientName,
            @JsonProperty("attendance_at") OffsetDateTime attendanceAt,
            @JsonProperty("paid_amount") BigDecimal paidAmount,
            @JsonProperty("payment_method") PaymentMethod paymentMethod,
            @JsonProperty("professional_share") BigDecimal professionalShare,
            @JsonProperty("app_fee") BigDecimal appFee,
            @JsonProperty("abated_at") OffsetDateTime abatedAt,
            @JsonProperty("settled_at") OffsetDateTime settledAt) {
    }

    /** historico-de-dividas (DEC-348): o periodo pedido, as linhas e o que nasceu, foi abatido e foi quitado nele. */
    public record History(
            @JsonProperty("date_from") java.time.LocalDate dateFrom,
            @JsonProperty("date_to") java.time.LocalDate dateTo,
            @JsonProperty("debt_amount") BigDecimal debtAmount,
            @JsonProperty("abated_amount") BigDecimal abatedAmount,
            @JsonProperty("settled_amount") BigDecimal settledAmount,
            @JsonProperty("items") List<Item> items) {
    }

    /** O dia do historico e o de Brasilia, como o dos atendimentos. */
    static final java.time.ZoneId ZONE = java.time.ZoneId.of("America/Sao_Paulo");

    /** O que o profissional ve: nada deve enquanto a divida nao for real; o simulado aparece a parte, como teste. */
    public record Debt(
            @JsonProperty("real") boolean real,
            @JsonProperty("open_amount") BigDecimal openAmount,
            @JsonProperty("simulated_amount") BigDecimal simulatedAmount,
            @JsonProperty("limit") BigDecimal limit,
            @JsonProperty("over_limit") boolean overLimit,
            @JsonProperty("pix_copy_paste") String pixCopyPaste,
            @JsonProperty("holder_name") String holderName,
            @JsonProperty("items") List<Item> items) {
    }

    public record Row(
            @JsonProperty("professional_id") UUID professionalId,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("simulated") boolean simulated) {
    }

    public boolean isReal() {
        return settings.flag(AppSettingService.DEBT_REAL, false);
    }

    /** No Recebi: grava a divida do corte pago por fora. Pix, teste, servico legado (sem divisao) e corte ja registrado nao geram. */
    public void recordOnReceived(Attendance attendance, PaymentMethod method) {
        settleAbatementOnPaid(attendance);
        if (attendance.isTest() || attendance.getProReceives() == null || attendance.getProfessional() == null
                || repository.existsByAttendanceIdAndOrigin(attendance.getId(), DebtOrigin.PAID_OUTSIDE)) {
            return;
        }
        // chave-profissional-paga-taxa: ligada, qualquer "Recebi" fora do gateway vira divida, em qualquer forma
        boolean feeKey = features != null
                && features.isEnabled(com.ospaulos.vupth.domain.feature.AppFeatureService.PROFESSIONAL_PAYS_FEE, attendance.getProfessional().getId());
        // encaixe-diluido (DEC-136): fora do Asaas, a metade do app no adicional do encaixe vira "a pagar" ao app, com ou sem a chave
        boolean viaGateway = paidViaGateway(attendance);
        BigDecimal fitInAppShare = viaGateway ? BigDecimal.ZERO : attendance.getFitInAppShare();
        // DEC-186 (e DEC-163): desligada nao ha cobranca nem divida, nem simulada; o profissional recebe tudo
        if (features != null && !feeKey) {
            saveDebt(attendance, fitInAppShare, true);
            return;
        }
        if (feeKey ? viaGateway : method == null || method == PaymentMethod.PIX) {
            saveDebt(attendance, fitInAppShare, !feeKey);
            return;
        }
        // DEC-127: o profissional recebeu received_amount (padrao: o valor com desconto; com multa, mais ela, DEC-406). O desconto e do app: ele repassa
        // pro_receives − amount_due ao profissional (o credito do cupom), entao o que o profissional deve e o recebido menos
        // min(pro_receives, amount_due). Pagou 22,90 de 32,90/30,00: 22,90 − 22,90 = 0 (e o app repassa 7,10); pagou o cheio, 32,90:
        // 32,90 − 22,90 = 10,00, que desfaz o repasse e deixa a diferenca de 2,90 do app.
        BigDecimal received = attendance.getReceivedAmount() != null ? attendance.getReceivedAmount() : attendance.getAmountDue();
        // o profissional fica com o que estipulou e com metade do adicional do encaixe; o resto e do app
        BigDecimal entitled = attendance.getProReceives().add(attendance.getFitInProfessionalShare());
        BigDecimal amount = received.subtract(entitled.min(attendance.getAmountDue()));
        if (amount.signum() <= 0) {
            return;
        }
        boolean simulated = !feeKey && !isReal();
        saveOutside(attendance, amount, simulated);
        log.info("[Debt] corte por fora — professional={} attendance={} R$ {} simulada={}",
                attendance.getProfessional().getId(), attendance.getId(), amount, simulated);
    }

    /**
     * Quitado pela cobranca do Asaas, e nao pelo "Recebi" de uma pessoa (DEC-406). Com o Asaas ligado a cobranca nasce quando o cliente
     * abre o pagamento; se ele paga por fora, ela ainda existe na hora do "Recebi" (so depois e cancelada) e o corte e por fora.
     */
    public static boolean paidViaGateway(Attendance attendance) {
        return attendance.getAsaasPaymentId() != null && attendance.getPaymentMarkedBy() == null
                && !"DELETED".equals(attendance.getAsaasStatus());
    }

    private void saveOutside(Attendance attendance, BigDecimal amount, boolean simulated) {
        ProfessionalDebt unused = repository.findByAttendanceIdAndOriginAndStatusIn(attendance.getId(), DebtOrigin.ABATEMENT,
                List.of(DebtStatus.PENDING, DebtStatus.CANCELED)).stream().findFirst().orElse(null);
        if (unused != null) {
            unused.becomePaidOutside(amount, simulated, OffsetDateTime.now());
            repository.save(unused);
            return;
        }
        repository.save(new ProfessionalDebt(attendance.getProfessional().getId(), attendance.getId(), amount,
                DebtOrigin.PAID_OUTSIDE, simulated, OffsetDateTime.now()));
    }

    /** So a metade do app no adicional do encaixe (DEC-136), quando nao ha outra divida do corte. */
    private void saveDebt(Attendance attendance, BigDecimal amount, boolean simulatedByKey) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        boolean simulated = simulatedByKey && !isReal();
        saveOutside(attendance, amount, simulated);
        log.info("[Debt] adicional do encaixe — professional={} attendance={} R$ {} simulada={}",
                attendance.getProfessional().getId(), attendance.getId(), amount, simulated);
    }

    @Transactional(readOnly = true)
    public Debt debtOf(UUID professionalId) {
        BigDecimal open = repository.sumOpen(professionalId, false);
        BigDecimal simulated = repository.sumOpen(professionalId, true);
        boolean over = open.compareTo(limit) >= 0 && open.signum() > 0;
        String pix = open.signum() > 0
                ? appPix.copyPaste(open, "VUPTHDIVIDA" + professionalId.toString().replace("-", "")) : null;
        // DEC-347: so o que esta em aberto; quitada some, e saldo zerado (o abatimento pagou tudo) = lista vazia
        List<ProfessionalDebt> rows = repository.findByProfessionalIdOrderByCreatedAtDesc(professionalId).stream()
                .filter(d -> d.getStatus() == DebtStatus.OPEN)
                .filter(d -> (d.isSimulated() ? simulated : open).signum() > 0)
                .toList();
        List<Item> items = withAttendances(rows);
        return new Debt(isReal(), open, simulated, limit, over, pix, pix != null && appPix.configured() ? appPix.holderName() : null,
                items);
    }

    private static Item item(ProfessionalDebt d, Attendance a) {
        boolean abatement = d.getOrigin() == DebtOrigin.ABATEMENT;
        if (a == null) {
            return new Item(d.getAttendanceId(), d.getAmount(), d.getOrigin(), d.getStatus(), d.isSimulated(), d.getCreatedAt(),
                    List.of(), null, null, null, null, null, abatement ? null : d.getAmount(), null, d.getSettledAt());
        }
        List<String> services = serviceNames(a);
        String client = a.getClient() != null ? a.getClient().getFirstName() : a.getGuestName();
        OffsetDateTime at = a.getStartTime() != null ? a.getStartTime() : a.getScheduledTime();
        BigDecimal paid = a.getReceivedAmount() != null ? a.getReceivedAmount() : a.getAmountDue();
        BigDecimal share = a.getProReceives() == null ? null : a.getProReceives().add(a.getFitInProfessionalShare());
        return new Item(d.getAttendanceId(), d.getAmount(), d.getOrigin(), d.getStatus(), d.isSimulated(), d.getCreatedAt(),
                services, client, at, paid, a.getPaymentMethod(), share, abatement ? null : d.getAmount(),
                abatement ? a.getPaymentConfirmedAt() : null, d.getSettledAt());
    }

    static List<String> serviceNames(Attendance a) {
        return a.getServiceItems() == null ? List.of() : a.getServiceItems().stream()
                .map(s -> s.getCustomName() != null && !s.getCustomName().isBlank() ? s.getCustomName()
                        : s.getServiceItemType() != null ? s.getServiceItemType().getDisplayName() : null)
                .filter(java.util.Objects::nonNull).toList();
    }

    private List<Item> withAttendances(List<ProfessionalDebt> rows) {
        java.util.Map<UUID, Attendance> byId = new java.util.HashMap<>();
        if (attendances != null && !rows.isEmpty()) {
            attendances.findAllById(rows.stream().map(ProfessionalDebt::getAttendanceId).distinct().toList())
                    .forEach(a -> byId.put(a.getId(), a));
        }
        return rows.stream().map(d -> item(d, byId.get(d.getAttendanceId()))).toList();
    }

    /**
     * historico-de-dividas (DEC-348): nada se apaga. Dividas, abatimentos e quitacoes do periodo (dia, semana ou mes: o app manda
     * as datas), os dias inclusos, no fuso de Brasilia. Sem datas, os ultimos 30 dias.
     */
    @Transactional(readOnly = true)
    public History history(UUID professionalId, java.time.LocalDate from, java.time.LocalDate to) {
        java.time.LocalDate end = to != null ? to : java.time.LocalDate.now(ZONE);
        java.time.LocalDate start = from != null ? from : end.minusDays(29);
        if (start.isAfter(end)) {
            java.time.LocalDate t = start;
            start = end;
            end = t;
        }
        OffsetDateTime fromAt = start.atStartOfDay(ZONE).toOffsetDateTime();
        OffsetDateTime toAt = end.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
        List<ProfessionalDebt> rows = repository.history(professionalId, fromAt, toAt);
        BigDecimal debt = BigDecimal.ZERO;
        BigDecimal abated = BigDecimal.ZERO;
        BigDecimal settled = BigDecimal.ZERO;
        for (ProfessionalDebt d : rows) {
            boolean bornHere = !d.getCreatedAt().isBefore(fromAt) && d.getCreatedAt().isBefore(toAt);
            if (bornHere && d.getOrigin() == DebtOrigin.ABATEMENT) {
                abated = abated.add(d.getAmount().negate());
            } else if (bornHere) {
                debt = debt.add(d.getAmount());
            }
            if (d.getStatus() == DebtStatus.SETTLED && d.getSettledAt() != null && !d.getSettledAt().isBefore(fromAt)
                    && d.getSettledAt().isBefore(toAt)) {
                settled = settled.add(d.getAmount());
            }
        }
        return new History(start, end, debt, abated, settled, withAttendances(rows));
    }

    /** O Painel (ou o ADMIN, depois do Pix ao app): quita a divida real em aberto do profissional. Devolve quanto quitou. */
    public BigDecimal settle(UUID professionalId) {
        OffsetDateTime now = OffsetDateTime.now();
        List<ProfessionalDebt> open = repository.findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, false);
        BigDecimal total = BigDecimal.ZERO;
        for (ProfessionalDebt d : open) {
            d.setStatus(DebtStatus.SETTLED);
            d.setSettledAt(now);
            total = total.add(d.getAmount());
        }
        repository.saveAll(open);
        log.info("[Debt] quitada — professional={} R$ {} ({} cortes)", professionalId, total, open.size());
        return total;
    }

    /** Dividas em aberto por profissional, para o Painel; as reais primeiro. */
    @Transactional(readOnly = true)
    public List<Row> openRows() {
        java.util.ArrayList<Row> rows = new java.util.ArrayList<>();
        repository.openByProfessional(false).forEach(r -> rows.add(new Row((UUID) r[0], (BigDecimal) r[1], false)));
        repository.openByProfessional(true).forEach(r -> rows.add(new Row((UUID) r[0], (BigDecimal) r[1], true)));
        return rows;
    }

    /** O abatimento de um servico pago pelo Asaas (DEC-343): ate R$ 5, nunca mais que a divida nem que a parte do profissional. */
    public static BigDecimal abatement(BigDecimal proReceives, BigDecimal openDebt) {
        if (proReceives == null || openDebt == null) {
            return BigDecimal.ZERO;
        }
        return openDebt.min(MAX_ABATEMENT).min(proReceives).max(BigDecimal.ZERO).setScale(2, java.math.RoundingMode.DOWN);
    }

    /**
     * Quanto abater da parte {@code toPro} que iria ao profissional na cobranca do Asaas: so da divida real (a simulada nao se cobra),
     * descontado o que outras cobrancas ainda nao pagas ja reservaram. Atendimento de teste nunca abate.
     */
    @Transactional(readOnly = true)
    public BigDecimal abatementFor(Attendance attendance, BigDecimal toPro) {
        if (attendance.isTest() || attendance.getProfessional() == null || toPro == null || toPro.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return abatement(toPro, repository.sumAbatable(attendance.getProfessional().getId()));
    }

    /** A cobranca saiu com o split menor: reserva o abatimento (PENDING), que so conta no saldo quando a cobranca e paga. */
    public void reserveAbatement(Attendance attendance, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || attendance.getProfessional() == null) {
            return;
        }
        ProfessionalDebt row = new ProfessionalDebt(attendance.getProfessional().getId(), attendance.getId(), amount.negate(),
                DebtOrigin.ABATEMENT, false, OffsetDateTime.now());
        row.setStatus(DebtStatus.PENDING);
        repository.save(row);
        log.info("[Debt] abatimento reservado — professional={} attendance={} R$ {}", attendance.getProfessional().getId(),
                attendance.getId(), amount);
    }

    /** Pago: pela cobranca do Asaas, o abatimento passa a contar; quitado de outro jeito (Recebi a mao), nada foi abatido. */
    private void settleAbatementOnPaid(Attendance attendance) {
        if (attendance.getId() == null) {
            return;
        }
        String status = attendance.getAsaasStatus();
        boolean viaAsaas = attendance.getAsaasPaymentId() != null && ("RECEIVED".equals(status) || "CONFIRMED".equals(status));
        List<ProfessionalDebt> pending = repository.findByAttendanceIdAndOriginAndStatusIn(attendance.getId(), DebtOrigin.ABATEMENT,
                List.of(DebtStatus.PENDING));
        pending.forEach(d -> d.setStatus(viaAsaas ? DebtStatus.OPEN : DebtStatus.CANCELED));
        if (!pending.isEmpty()) {
            repository.saveAll(pending);
            log.info("[Debt] abatimento {} — attendance={}", viaAsaas ? "aplicado" : "cancelado (quitado fora do Asaas)",
                    attendance.getId());
            // DEC-347: o abatimento pagou tudo — a divida zerada vira quitada (some da lista do profissional e do Painel)
            UUID pro = pending.get(0).getProfessionalId();
            BigDecimal net = viaAsaas ? repository.sumOpen(pro, false) : null;
            if (net != null && net.signum() == 0) {
                settle(pro);
            }
        }
    }

    /** A cobranca foi cancelada ou estornada: o abatimento dela (reservado ou ja aplicado) deixa de valer e a divida volta. */
    public void cancelAbatement(Attendance attendance) {
        if (attendance.getId() == null) {
            return;
        }
        List<ProfessionalDebt> rows = repository.findByAttendanceIdAndOriginAndStatusIn(attendance.getId(), DebtOrigin.ABATEMENT,
                List.of(DebtStatus.PENDING, DebtStatus.OPEN));
        rows.forEach(d -> d.setStatus(DebtStatus.CANCELED));
        if (!rows.isEmpty()) {
            repository.saveAll(rows);
            log.info("[Debt] abatimento cancelado — attendance={}", attendance.getId());
        }
    }
}
