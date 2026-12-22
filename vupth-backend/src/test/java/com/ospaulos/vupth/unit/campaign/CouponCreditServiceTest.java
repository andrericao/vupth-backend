package com.ospaulos.vupth.unit.campaign;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.event.AttendanceFinishedEvent;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.campaign.service.CouponCreditService;
import com.ospaulos.vupth.domain.professional.model.Professional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** O desconto do cupom vira credito do profissional so quando o corte termina, uma vez, e nunca no teste. */
class CouponCreditServiceTest {

    private final CouponCreditRepository credits = mock(CouponCreditRepository.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final CouponCreditService service = new CouponCreditService(credits, attendances, campaigns);

    private Attendance attendance(AttendanceStatus status, String discount, boolean coupon, boolean test) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setStatus(status);
        a.setDiscount(new BigDecimal(discount));
        a.setCouponCampaignId(coupon ? UUID.randomUUID() : null);
        a.setTest(test);
        Professional p = mock(Professional.class);
        when(p.getId()).thenReturn(UUID.randomUUID());
        a.setProfessional(p);
        when(attendances.findByIdEager(a.getId())).thenReturn(Optional.of(a));
        return a;
    }

    @Test
    @DisplayName("concluido com cupom: credita o desconto ao profissional")
    void credits() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        service.credit(a.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c ->
                c.getAmount().compareTo(new BigDecimal("5.00")) == 0
                        && c.getBeneficiaryId().equals(a.getProfessional().getId())
                        && c.getAttendanceId().equals(a.getId())));
    }

    @Test
    @DisplayName("DEC-186: com a chave de taxa desligada o app cobre o desconto inteiro (R$ 32,90 − R$ 22,90 = R$ 10,00); ligada, a diferenca do declarado")
    void creditFollowsTheFeeKey() {
        var feeService = mock(com.ospaulos.vupth.domain.feature.ProfessionalFeeService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "feeService", feeService);
        when(feeService.active(any())).thenReturn(false, true);

        Attendance off = attendance(AttendanceStatus.FINISHED, "10.00", true, false);
        off.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(off, "proReceives", new BigDecimal("30.00"));
        service.credit(off.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c -> c.getAmount().compareTo(new BigDecimal("10.00")) == 0));

        Attendance on = attendance(AttendanceStatus.FINISHED, "10.00", true, false);
        on.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(on, "proReceives", new BigDecimal("30.00"));
        service.credit(on.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c -> c.getAmount().compareTo(new BigDecimal("7.10")) == 0));
    }

    @Test
    @DisplayName("DEC-127: com divisao, o app repassa a diferenca (R$ 30,00 − R$ 22,90 = R$ 7,10), nao o desconto inteiro")
    void creditsTheDifference() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "10.00", true, false);
        a.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(a, "proReceives", new BigDecimal("30.00"));
        service.credit(a.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c -> c.getAmount().compareTo(new BigDecimal("7.10")) == 0));

        Attendance small = attendance(AttendanceStatus.FINISHED, "2.00", true, false);
        small.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(small, "proReceives", new BigDecimal("30.00"));
        service.credit(small.getId()); // 30,90 ja cobre os 30,00: a tarifa absorve, nada a repassar
        verify(credits, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    @DisplayName("encaixe (DEC-136): o adicional nao mexe no repasse do cupom (segue R$ 7,10 por fora e R$ 4,09 pelo Asaas)")
    void fitInExtraDoesNotChangeTheRepass() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "10.00", true, false);
        a.setTotalValue(new BigDecimal("32.90"));
        a.setFitInExtra(new BigDecimal("10.00"));
        org.springframework.test.util.ReflectionTestUtils.setField(a, "proReceives", new BigDecimal("30.00"));
        service.credit(a.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c ->
                c.getAttendanceId().equals(a.getId()) && c.getAmount().compareTo(new BigDecimal("7.10")) == 0));

        Attendance g = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        g.setTotalValue(new BigDecimal("32.90"));
        g.setFitInExtra(new BigDecimal("10.00"));
        org.springframework.test.util.ReflectionTestUtils.setField(g, "proReceives", new BigDecimal("30.00"));
        g.setAsaasPaymentId("pay_1");
        g.setAsaasSplitAmount(new BigDecimal("30.91")); // 25,91 do corte + 5,00 (metade do adicional)
        service.credit(g.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c ->
                c.getAttendanceId().equals(g.getId()) && c.getAmount().compareTo(new BigDecimal("4.09")) == 0));
    }

    @Test
    @DisplayName("pelo Asaas (fatia 2): o profissional recebeu o split ja sem a tarifa (R$ 25,91 de R$ 30,00) e o app repassa R$ 4,09")
    void creditsWhatTheGatewayDidNotDeliver() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        a.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(a, "proReceives", new BigDecimal("30.00"));
        a.setAsaasPaymentId("pay_1");
        a.setAsaasSplitAmount(new BigDecimal("25.91"));
        service.credit(a.getId());
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(c -> c.getAmount().compareTo(new BigDecimal("4.09")) == 0));
    }

    @Test
    @DisplayName("nao credita: sem concluir, sem cupom, sem desconto, em teste, ja creditado ou atendimento inexistente")
    void doesNotCredit() {
        service.credit(attendance(AttendanceStatus.IN_PROGRESS, "5.00", true, false).getId());
        service.credit(attendance(AttendanceStatus.FINISHED, "5.00", false, false).getId());
        service.credit(attendance(AttendanceStatus.FINISHED, "0.00", true, false).getId());
        service.credit(attendance(AttendanceStatus.FINISHED, "5.00", true, true).getId());
        Attendance done = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        when(credits.existsByAttendanceId(done.getId())).thenReturn(true);
        service.credit(done.getId());
        service.credit(UUID.randomUUID());
        verify(credits, never()).save(any());
    }

    @Test
    @DisplayName("o evento de fim de atendimento credita; uma falha so e logada")
    void eventNeverBreaks() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        service.onFinished(new AttendanceFinishedEvent(a.getId()));
        verify(credits).save(any());

        Attendance broken = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        when(credits.existsByAttendanceId(broken.getId())).thenThrow(new IllegalStateException("banco fora"));
        service.onFinished(new AttendanceFinishedEvent(broken.getId()));
        assertThat(true).isTrue();
    }

    /** Corte de 32,90/30,00 com cupom de 10,00, ja terminado, e o credito de 7,10 gravado no fim. */
    private Attendance finishedWithCredit(CouponCredit credit) {
        Attendance a = attendance(AttendanceStatus.FINISHED, "10.00", true, false);
        a.setTotalValue(new BigDecimal("32.90"));
        org.springframework.test.util.ReflectionTestUtils.setField(a, "proReceives", new BigDecimal("30.00"));
        when(credits.findByAttendanceIdIn(any())).thenReturn(credit == null ? java.util.List.of() : java.util.List.of(credit));
        return a;
    }

    private static CouponCredit credit(String amount) {
        return new CouponCredit(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(amount), java.time.OffsetDateTime.now());
    }

    @Test
    @DisplayName("DEC-412: a cobranca nasceu depois do fim — no pagamento o credito vira 30,00 menos o split (9,09; com multa, 4,09)")
    void adjustedWhenPaid() {
        CouponCredit c = credit("7.10");
        Attendance a = finishedWithCredit(c);
        a.setAsaasPaymentId("pay_1");
        a.setAsaasSplitAmount(new BigDecimal("20.91"));
        service.onPaid(a);
        assertThat(c.getAmount()).isEqualByComparingTo("9.09");
        verify(credits).save(c);

        a.setAsaasSplitAmount(new BigDecimal("25.91"));
        service.onPaid(a);
        assertThat(c.getAmount()).isEqualByComparingTo("4.09");

        // a multa cobriu o desconto inteiro: nada a repassar
        a.setAsaasSplitAmount(new BigDecimal("30.00"));
        service.onPaid(a);
        verify(credits).delete(c);
    }

    @Test
    @DisplayName("pago em dinheiro com a cobranca aberta: vale por fora (7,10); sem credito gravado, o pagamento grava")
    void adjustedWhenPaidOutside() {
        CouponCredit c = credit("9.09");
        Attendance a = finishedWithCredit(c);
        a.setAsaasPaymentId("pay_1");
        a.setAsaasSplitAmount(new BigDecimal("20.91"));
        a.setPaymentMarkedBy(UUID.randomUUID());
        service.onPaid(a);
        assertThat(c.getAmount()).isEqualByComparingTo("7.10");

        Attendance none = finishedWithCredit(null);
        service.onPaid(none);
        verify(credits).save(org.mockito.ArgumentMatchers.<CouponCredit>argThat(x -> x != c && x.getAmount().compareTo(new BigDecimal("7.10")) == 0));
    }

    @Test
    @DisplayName("nao mexe: credito ja pago, valor igual, corte nao terminado, de teste ou sem cupom")
    void leftAlone() {
        CouponCredit paid = credit("5.00");
        org.springframework.test.util.ReflectionTestUtils.setField(paid, "paidAt", java.time.OffsetDateTime.now());
        service.onPaid(finishedWithCredit(paid));
        assertThat(paid.getAmount()).isEqualByComparingTo("5.00");
        service.onPaid(finishedWithCredit(credit("7.10")));
        Attendance going = finishedWithCredit(credit("1.00"));
        going.setStatus(AttendanceStatus.IN_PROGRESS);
        service.onPaid(going);
        service.onPaid(attendance(AttendanceStatus.FINISHED, "5.00", false, false));
        service.onPaid(attendance(AttendanceStatus.FINISHED, "5.00", true, true));
        service.onPaid(null);
        verify(credits, never()).save(any());
        verify(credits, never()).delete(any());
    }

    @Test
    @DisplayName("DEC-303: iniciado sem codigo, so credita depois que o cliente confirma; contestado, nunca")
    void startedWithoutCodeWaitsForTheClient() {
        Attendance a = attendance(AttendanceStatus.FINISHED, "5.00", true, false);
        a.setStartedWithoutCode(true);
        service.credit(a.getId());
        service.onPaid(a);
        a.setStartClientConfirmed(false);
        service.credit(a.getId());
        service.onPaid(a);
        verify(credits, never()).save(any());
        a.setStartClientConfirmed(true);
        service.credit(a.getId());
        verify(credits).save(any());
    }
}
