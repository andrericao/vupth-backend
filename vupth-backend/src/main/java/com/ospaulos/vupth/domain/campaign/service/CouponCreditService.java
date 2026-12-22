package com.ospaulos.vupth.domain.campaign.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.event.AttendanceFinishedEvent;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.referral.service.AdminReferralService;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * O app arca o desconto do cupom (cupom-ativado-em-configuracoes): quando o corte termina, o desconto vira credito do
 * profissional, que recebe o valor cheio — o cliente pagou menos. O credito entra no painel de pagamentos da campanha.
 * Corte de teste (DEC-106) nao gera credito: nada e pago de verdade.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponCreditService {

    private final CouponCreditRepository creditRepository;
    private final AttendanceRepository attendanceRepository;
    private final CampaignRepository campaignRepository;

    /** campos-seguem-a-chave (DEC-186). Opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.feature.ProfessionalFeeService feeService;

    public record Item(
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("campaign") String campaign,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("created_at") OffsetDateTime createdAt,
            @JsonProperty("paid_at") OffsetDateTime paidAt) {
    }

    public record Credits(
            @JsonProperty("open_amount") BigDecimal openAmount,
            @JsonProperty("next_payout") LocalDate nextPayout,
            @JsonProperty("items") List<Item> items) {
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onFinished(AttendanceFinishedEvent event) {
        try {
            credit(event.attendanceId());
        } catch (Exception e) {
            log.error("[Coupon] credito falhou — attendance={}: {}", event.attendanceId(), e.getMessage(), e);
        }
    }

    /**
     * Cria o credito do desconto do corte concluido, uma vez so.
     * Transacao propria: a confirmacao do inicio sem codigo (DEC-303) chama daqui depois do commit, e sem ela o credito nao era gravado.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void credit(UUID attendanceId) {
        Attendance a = attendanceRepository.findByIdEager(attendanceId).orElse(null);
        if (a == null || a.getStatus() != AttendanceStatus.FINISHED || a.getCouponCampaignId() == null
                || a.getDiscount() == null || a.getDiscount().signum() <= 0 || a.isTest() || a.benefitsOnHold()
                || creditRepository.existsByAttendanceId(attendanceId)) {
            return;
        }
        save(a);
    }

    /**
     * credito-do-cupom-no-recebimento (DEC-412): so no pagamento se sabe quanto chegou ao profissional. A cobranca do Asaas costuma
     * nascer depois do fim do corte, entao o credito gravado no fim e refeito aqui com o que ele recebeu de fato: 30,00 − 20,91 = 9,09,
     * e nao 30,00 − 22,90. Credito ja pago nao muda. Corte ainda nao terminado: o fim do atendimento grava.
     */
    public void onPaid(Attendance a) {
        if (a == null || a.getId() == null || a.getStatus() != AttendanceStatus.FINISHED || a.getCouponCampaignId() == null
                || a.getDiscount() == null || a.getDiscount().signum() <= 0 || a.isTest() || a.benefitsOnHold()) {
            return;
        }
        CouponCredit credit = creditRepository.findByAttendanceIdIn(List.of(a.getId())).stream().findFirst().orElse(null);
        if (credit == null) {
            save(a);
            return;
        }
        BigDecimal amount = repass(a);
        if (credit.getAmount().compareTo(amount) == 0) {
            return;
        }
        if (credit.getPaidAt() != null) {
            log.warn("[Coupon] credito ja pago com outro valor — attendance={} pago=R$ {} devido=R$ {}", a.getId(),
                    credit.getAmount(), amount);
            return;
        }
        log.info("[Coupon] credito acertado no pagamento — attendance={} de R$ {} para R$ {}", a.getId(), credit.getAmount(), amount);
        if (amount.signum() <= 0) {
            creditRepository.delete(credit);
            return;
        }
        credit.adjustTo(amount);
        creditRepository.save(credit);
    }

    private void save(Attendance a) {
        BigDecimal amount = repass(a);
        if (amount.signum() <= 0) {
            return; // a tarifa do app absorve o desconto: nada a repassar
        }
        creditRepository.save(new CouponCredit(a.getCouponCampaignId(), a.getId(), a.getProfessional().getId(),
                amount, OffsetDateTime.now()));
        log.info("[Coupon] credito — campaign={} attendance={} para={} R$ {}",
                a.getCouponCampaignId(), a.getId(), a.getProfessional().getId(), amount);
    }

    /**
     * DEC-127: o app repassa a diferenca entre o que o profissional estipulou e o que o cliente paga com desconto
     * (R$ 30,00 − R$ 22,90 = R$ 7,10), nao o desconto inteiro: os R$ 2,90 de tarifa e margem sao do app. Servico legado
     * (sem divisao): o desconto inteiro, como antes.
     *
     * <p>DEC-186: com a chave de taxa desligada o profissional recebe o total, entao a diferenca parte dele
     * (R$ 32,90 − R$ 22,90 = R$ 10,00).</p>
     */
    BigDecimal repass(Attendance a) {
        if (a.getProReceives() == null) {
            return a.getDiscount();
        }
        // pelo Asaas o profissional recebe o split (ja sem a tarifa, que o app paga): o app repassa o resto (decisao do Andre, 29/10)
        // o adicional do encaixe (DEC-136) nao entra na conta do desconto: tira a metade do profissional (gateway) ou o adicional todo
        // quitado a mao com a cobranca ainda aberta e por fora (DEC-406): o split nao saiu
        BigDecimal received = a.isViaGateway() && a.getPaymentMarkedBy() == null ? a.getAsaasSplitAmount().subtract(a.getFitInProfessionalShare())
                : a.getAmountDue().subtract(a.getFitInExtra());
        BigDecimal entitled = feeService == null ? a.getProReceives()
                : com.ospaulos.vupth.domain.feature.ProfessionalFeeService.entitled(a, feeService.active(a.getProfessional().getId()));
        return entitled.subtract(received).max(BigDecimal.ZERO);
    }

    /** Ao profissional: o que o app deve a ele pelos descontos e quando e o proximo pagamento. */
    @Transactional(readOnly = true)
    public Credits creditsOf(UUID userId) {
        List<CouponCredit> credits = creditRepository.findByBeneficiaryIdOrderByCreatedAtDesc(userId);
        Map<UUID, Campaign> campaigns = campaignRepository.findAllById(
                        credits.stream().map(CouponCredit::getCampaignId).distinct().toList())
                .stream().collect(Collectors.toMap(Campaign::getId, Function.identity()));
        LocalDate today = LocalDate.now(BusinessClock.zone());
        BigDecimal open = credits.stream().filter(c -> c.getPaidAt() == null)
                .map(CouponCredit::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        LocalDate next = credits.stream().filter(c -> c.getPaidAt() == null)
                .map(c -> campaigns.get(c.getCampaignId()))
                .filter(Objects::nonNull)
                .map(c -> AdminReferralService.nextPayoutOn(c.getPayoutPeriod(), c.getPayoutDay(), today))
                .filter(Objects::nonNull)
                .min(LocalDate::compareTo).orElse(null);
        List<Item> items = credits.stream()
                .map(c -> new Item(c.getAttendanceId(),
                        campaigns.containsKey(c.getCampaignId()) ? campaigns.get(c.getCampaignId()).getName() : null,
                        c.getAmount(), c.getCreatedAt(), c.getPaidAt()))
                .toList();
        return new Credits(open, next, items);
    }
}
