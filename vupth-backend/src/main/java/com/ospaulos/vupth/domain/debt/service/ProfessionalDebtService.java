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

    @Value("${vupth.debt.limit:25.00}")
    private BigDecimal limit = new BigDecimal("25.00");

    public record Item(
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("origin") DebtOrigin origin,
            @JsonProperty("status") DebtStatus status,
            @JsonProperty("simulated") boolean simulated,
            @JsonProperty("created_at") OffsetDateTime createdAt) {
    }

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
        BigDecimal fitInAppShare = attendance.getAsaasPaymentId() == null ? attendance.getFitInAppShare() : BigDecimal.ZERO;
        // DEC-186 (e DEC-163): desligada nao ha cobranca nem divida, nem simulada; o profissional recebe tudo
        if (features != null && !feeKey) {
            saveDebt(attendance, fitInAppShare, true);
            return;
        }
        if (feeKey ? attendance.getAsaasPaymentId() != null : method == null || method == PaymentMethod.PIX) {
            saveDebt(attendance, fitInAppShare, !feeKey);
            return;
        }
        // DEC-127: o profissional recebeu received_amount (padrao: o valor com desconto). O desconto e do app: ele repassa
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
        repository.save(new ProfessionalDebt(attendance.getProfessional().getId(), attendance.getId(), amount,
                DebtOrigin.PAID_OUTSIDE, simulated, OffsetDateTime.now()));
        log.info("[Debt] corte por fora — professional={} attendance={} R$ {} simulada={}",
                attendance.getProfessional().getId(), attendance.getId(), amount, simulated);
    }

    /** So a metade do app no adicional do encaixe (DEC-136), quando nao ha outra divida do corte. */
    private void saveDebt(Attendance attendance, BigDecimal amount, boolean simulatedByKey) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        boolean simulated = simulatedByKey && !isReal();
        repository.save(new ProfessionalDebt(attendance.getProfessional().getId(), attendance.getId(), amount,
                DebtOrigin.PAID_OUTSIDE, simulated, OffsetDateTime.now()));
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
        List<Item> items = repository.findByProfessionalIdOrderByCreatedAtDesc(professionalId).stream()
                .map(d -> new Item(d.getAttendanceId(), d.getAmount(), d.getOrigin(), d.getStatus(), d.isSimulated(),
                        d.getCreatedAt()))
                .toList();
        return new Debt(isReal(), open, simulated, limit, over, pix, pix != null && appPix.configured() ? appPix.holderName() : null,
                items);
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
