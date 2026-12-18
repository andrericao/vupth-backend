package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.debt.service.ProfessionalDebtService;
import com.ospaulos.vupth.domain.payment.PaymentMethod;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.infrastructure.config.AppPix;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A divida do pagamento por fora: quando nasce, quando e simulada, o limite de R$ 25 e o abatimento de ate R$ 5 (DEC-343). */
class ProfessionalDebtServiceTest {

    private final ProfessionalDebtRepository repository = mock(ProfessionalDebtRepository.class);
    private final AppSettingService settings = mock(AppSettingService.class);
    private final AppPix appPix = new AppPix("+5511999999999", "VUPTH", "SAO PAULO");
    private final ProfessionalDebtService service = new ProfessionalDebtService(repository, settings, appPix);
    private final UUID professionalId = UUID.randomUUID();

    private Attendance attendance(String total, String proReceives, boolean test) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setTotalValue(new BigDecimal(total));
        a.setTest(test);
        ReflectionTestUtils.setField(a, "proReceives", proReceives == null ? null : new BigDecimal(proReceives));
        Professional p = mock(Professional.class);
        when(p.getId()).thenReturn(professionalId);
        a.setProfessional(p);
        return a;
    }

    @Test
    @DisplayName("chave-profissional-paga-taxa: ligada, o Recebi sem forma vira divida real; pelo gateway nao; desligada, nenhuma forma vira")
    void feeKey() {
        var features = mock(com.ospaulos.vupth.domain.feature.AppFeatureService.class);
        ReflectionTestUtils.setField(service, "features", features);
        Attendance a = attendance("32.90", "30.00", false);

        service.recordOnReceived(a, null);
        service.recordOnReceived(a, com.ospaulos.vupth.domain.payment.PaymentMethod.CARTAO); // DEC-186: desligada, nem simulada
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());

        when(features.isEnabled("profissional_paga_taxa", professionalId)).thenReturn(true);
        a.setAsaasPaymentId("pay_1");
        service.recordOnReceived(a, null);
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());

        a.setAsaasPaymentId(null);
        service.recordOnReceived(a, null);
        var captor = org.mockito.ArgumentCaptor.forClass(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt.class);
        org.mockito.Mockito.verify(repository).save(captor.capture());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().isSimulated()).isFalse();
    }

    @Test
    @DisplayName("por fora grava a divida inteira (R$ 32,90 - R$ 30,00 = R$ 2,90), simulada com a flag desligada e real com ela ligada")
    void recordsWholeDifference() {
        when(settings.flag(AppSettingService.DEBT_REAL, false)).thenReturn(false);
        service.recordOnReceived(attendance("32.90", "30.00", false), PaymentMethod.CARTAO);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAmount().compareTo(new BigDecimal("2.90")) == 0 && d.isSimulated() && d.getStatus() == DebtStatus.OPEN));

        when(settings.flag(AppSettingService.DEBT_REAL, false)).thenReturn(true);
        service.recordOnReceived(attendance("32.90", "30.00", false), PaymentMethod.NOTA);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d -> !d.isSimulated()));
    }

    @Test
    @DisplayName("DEC-127: com cupom a divida e o que passa do estipulado, nao o preco cheio (R$ 22,90 - R$ 30,00 = nada; o app repassa)")
    void discountIsTheAppsNotTheProfessionals() {
        Attendance discounted = attendance("32.90", "30.00", false);
        discounted.setDiscount(new BigDecimal("10.00"));
        service.recordOnReceived(discounted, PaymentMethod.CARTAO);
        verify(repository, never()).save(any());

        Attendance small = attendance("32.90", "30.00", false);
        small.setDiscount(new BigDecimal("1.00"));
        service.recordOnReceived(small, PaymentMethod.CARTAO);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d -> d.getAmount().compareTo(new BigDecimal("1.90")) == 0));
    }

    @Test
    @DisplayName("DEC-127: cliente com cupom de R$ 10,00 que pagou o cheio (R$ 32,90) ao profissional: a divida desfaz o repasse (R$ 10,00)")
    void paidFullDespiteDiscount() {
        Attendance full = attendance("32.90", "30.00", false);
        full.setDiscount(new BigDecimal("10.00"));
        full.setReceivedAmount(new BigDecimal("32.90"));
        service.recordOnReceived(full, PaymentMethod.CARTAO);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d -> d.getAmount().compareTo(new BigDecimal("10.00")) == 0));
    }

    @Test
    @DisplayName("encaixe (DEC-136): por fora a divida soma a metade do app no adicional (2,90 + 7,51); no Pix direto, so os 7,51")
    void fitInExtraAppShare() {
        Attendance card = attendance("32.90", "30.00", false);
        card.setFitInExtra(new BigDecimal("15.01"));
        service.recordOnReceived(card, PaymentMethod.CARTAO);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAttendanceId().equals(card.getId()) && d.getAmount().compareTo(new BigDecimal("10.41")) == 0));

        Attendance pix = attendance("32.90", "30.00", false);
        pix.setFitInExtra(new BigDecimal("15.01"));
        service.recordOnReceived(pix, PaymentMethod.PIX);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAttendanceId().equals(pix.getId()) && d.getAmount().compareTo(new BigDecimal("7.51")) == 0));
    }

    @Test
    @DisplayName("encaixe (DEC-136): com a chave de taxa desligada, a metade do app no adicional ainda vira divida; pelo Asaas, nao")
    void fitInExtraWithFeeKey() {
        var features = mock(com.ospaulos.vupth.domain.feature.AppFeatureService.class);
        ReflectionTestUtils.setField(service, "features", features);
        Attendance off = attendance("32.90", "30.00", false);
        off.setFitInExtra(new BigDecimal("10.00"));
        service.recordOnReceived(off, PaymentMethod.CARTAO);
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAttendanceId().equals(off.getId()) && d.getAmount().compareTo(new BigDecimal("5.00")) == 0));

        when(features.isEnabled("profissional_paga_taxa", professionalId)).thenReturn(true);
        Attendance viaGateway = attendance("32.90", "30.00", false);
        viaGateway.setFitInExtra(new BigDecimal("10.00"));
        viaGateway.setAsaasPaymentId("pay_1");
        service.recordOnReceived(viaGateway, null);
        verify(repository, never()).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAttendanceId().equals(viaGateway.getId())));
    }

    @Test
    @DisplayName("nao grava: Pix, sem forma, teste, servico legado, sem diferenca ou corte ja registrado")
    void doesNotRecord() {
        service.recordOnReceived(attendance("32.90", "30.00", false), PaymentMethod.PIX);
        service.recordOnReceived(attendance("32.90", "30.00", false), null);
        service.recordOnReceived(attendance("32.90", "30.00", true), PaymentMethod.CARTAO);
        service.recordOnReceived(attendance("32.90", null, false), PaymentMethod.CARTAO);
        service.recordOnReceived(attendance("30.00", "30.00", false), PaymentMethod.CARTAO);
        Attendance done = attendance("32.90", "30.00", false);
        when(repository.existsByAttendanceIdAndOrigin(done.getId(), com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE)).thenReturn(true);
        service.recordOnReceived(done, PaymentMethod.CARTAO);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a divida real a partir de R$ 25 avisa e traz o Pix de cobranca; a simulada nunca conta")
    void limit() {
        when(repository.sumOpen(professionalId, false)).thenReturn(new BigDecimal("24.90"));
        when(repository.sumOpen(professionalId, true)).thenReturn(new BigDecimal("80.00"));
        when(repository.findByProfessionalIdOrderByCreatedAtDesc(professionalId)).thenReturn(List.of());
        var under = service.debtOf(professionalId);
        assertThat(under.overLimit()).isFalse();
        assertThat(under.simulatedAmount()).isEqualByComparingTo("80.00");
        assertThat(under.pixCopyPaste()).isNotNull();

        when(repository.sumOpen(professionalId, false)).thenReturn(new BigDecimal("25.00"));
        assertThat(service.debtOf(professionalId).overLimit()).isTrue();

        when(repository.sumOpen(professionalId, false)).thenReturn(BigDecimal.ZERO);
        var none = service.debtOf(professionalId);
        assertThat(none.overLimit()).isFalse();
        assertThat(none.pixCopyPaste()).isNull();
    }

    @Test
    @DisplayName("quitar marca as reais em aberto e soma; abatimento: ate R$ 5, nunca mais que a divida nem que a parte do profissional")
    void settleAndAbatement() {
        ProfessionalDebt a = new ProfessionalDebt(professionalId, UUID.randomUUID(), new BigDecimal("2.90"),
                com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE, false, java.time.OffsetDateTime.now());
        ProfessionalDebt b = new ProfessionalDebt(professionalId, UUID.randomUUID(), new BigDecimal("2.90"),
                com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE, false, java.time.OffsetDateTime.now());
        when(repository.findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, false))
                .thenReturn(List.of(a, b));
        assertThat(service.settle(professionalId)).isEqualByComparingTo("5.80");
        assertThat(a.getStatus()).isEqualTo(DebtStatus.SETTLED);
        assertThat(b.getSettledAt()).isNotNull();

        assertThat(ProfessionalDebtService.abatement(new BigDecimal("27.10"), new BigDecimal("2.90"))).isEqualByComparingTo("2.90");
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("10.00"), new BigDecimal("30.00"))).isEqualByComparingTo("5.00");
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("10.00"), BigDecimal.ZERO)).isEqualByComparingTo("0");
        // DEC-343: receberia R$ 30 com R$ 40 de divida, recebe R$ 25; o teto nao depende do valor do servico
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("30.00"), new BigDecimal("40.00"))).isEqualByComparingTo("5.00");
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("100.00"), new BigDecimal("40.00"))).isEqualByComparingTo("5.00");
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("3.00"), new BigDecimal("40.00"))).isEqualByComparingTo("3.00");
        assertThat(ProfessionalDebtService.abatement(new BigDecimal("30.00"), new BigDecimal("-2.00"))).isEqualByComparingTo("0");
        assertThat(ProfessionalDebtService.abatement(null, new BigDecimal("4.00"))).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("abatimento-da-divida (DEC-343): so da divida real menos o ja reservado; teste nao abate; reserva PENDING e negativa")
    void abatementForAndReserve() {
        Attendance a = attendance("32.90", "30.00", false);
        when(repository.sumAbatable(professionalId)).thenReturn(new BigDecimal("7.20"));
        assertThat(service.abatementFor(a, new BigDecimal("30.00"))).isEqualByComparingTo("5.00");
        when(repository.sumAbatable(professionalId)).thenReturn(new BigDecimal("2.20"));
        assertThat(service.abatementFor(a, new BigDecimal("30.00"))).isEqualByComparingTo("2.20");
        assertThat(service.abatementFor(attendance("32.90", "30.00", true), new BigDecimal("30.00"))).isEqualByComparingTo("0");
        assertThat(service.abatementFor(a, BigDecimal.ZERO)).isEqualByComparingTo("0");

        service.reserveAbatement(a, BigDecimal.ZERO);
        verify(repository, never()).save(any());
        service.reserveAbatement(a, new BigDecimal("5.00"));
        verify(repository).save(org.mockito.ArgumentMatchers.<ProfessionalDebt>argThat(d ->
                d.getAmount().compareTo(new BigDecimal("-5.00")) == 0 && d.getStatus() == DebtStatus.PENDING
                        && d.getOrigin() == com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT && !d.isSimulated()
                        && d.getAttendanceId().equals(a.getId())));
    }

    private ProfessionalDebt pendingAbatement(Attendance a) {
        ProfessionalDebt d = new ProfessionalDebt(professionalId, a.getId(), new BigDecimal("-5.00"),
                com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT, false, java.time.OffsetDateTime.now());
        d.setStatus(DebtStatus.PENDING);
        return d;
    }

    @Test
    @DisplayName("pago pelo Asaas o abatimento passa a contar (OPEN); quitado a mao, cancela; cobranca cancelada ou estornada, cancela")
    void abatementLifecycle() {
        var abatement = com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT;
        Attendance viaAsaas = attendance("32.90", "30.00", false);
        viaAsaas.setAsaasPaymentId("pay_1");
        viaAsaas.setAsaasStatus("RECEIVED");
        ProfessionalDebt paid = pendingAbatement(viaAsaas);
        when(repository.findByAttendanceIdAndOriginAndStatusIn(viaAsaas.getId(), abatement, List.of(DebtStatus.PENDING)))
                .thenReturn(List.of(paid));
        service.recordOnReceived(viaAsaas, PaymentMethod.PIX);
        assertThat(paid.getStatus()).isEqualTo(DebtStatus.OPEN);

        Attendance manual = attendance("32.90", "30.00", false);
        manual.setAsaasPaymentId("pay_2");
        manual.setAsaasStatus("DELETED");
        ProfessionalDebt dropped = pendingAbatement(manual);
        when(repository.findByAttendanceIdAndOriginAndStatusIn(manual.getId(), abatement, List.of(DebtStatus.PENDING)))
                .thenReturn(List.of(dropped));
        service.recordOnReceived(manual, PaymentMethod.CARTAO);
        assertThat(dropped.getStatus()).isEqualTo(DebtStatus.CANCELED);

        Attendance refunded = attendance("32.90", "30.00", false);
        ProfessionalDebt applied = pendingAbatement(refunded);
        applied.setStatus(DebtStatus.OPEN);
        when(repository.findByAttendanceIdAndOriginAndStatusIn(refunded.getId(), abatement, List.of(DebtStatus.PENDING, DebtStatus.OPEN)))
                .thenReturn(List.of(applied));
        service.cancelAbatement(refunded);
        assertThat(applied.getStatus()).isEqualTo(DebtStatus.CANCELED);

        Attendance none = attendance("32.90", "30.00", false);
        when(repository.findByAttendanceIdAndOriginAndStatusIn(any(), any(), any())).thenReturn(List.of());
        service.cancelAbatement(none);
        Attendance noId = new Attendance();
        service.cancelAbatement(noId);
        verify(repository, org.mockito.Mockito.times(3)).saveAll(any());
    }

    @Test
    @DisplayName("o Painel lista as dividas em aberto, reais e simuladas")
    void rows() {
        UUID p = UUID.randomUUID();
        when(repository.openByProfessional(false)).thenReturn(List.<Object[]>of(new Object[]{p, new BigDecimal("5.80")}));
        when(repository.openByProfessional(true)).thenReturn(List.<Object[]>of(new Object[]{p, new BigDecimal("2.90")}));
        var rows = service.openRows();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).simulated()).isFalse();
        assertThat(rows.get(1).simulated()).isTrue();
        when(settings.flag(AppSettingService.DEBT_REAL, false)).thenReturn(true);
        assertThat(service.isReal()).isTrue();
    }

    private ProfessionalDebt row(UUID attendanceId, String amount, com.ospaulos.vupth.domain.debt.model.DebtOrigin origin,
                                 DebtStatus status, boolean simulated) {
        ProfessionalDebt d = new ProfessionalDebt(professionalId, attendanceId, new BigDecimal(amount), origin, simulated,
                java.time.OffsetDateTime.now());
        d.setStatus(status);
        return d;
    }

    @Test
    @DisplayName("detalhe-da-divida (DEC-347): so as abertas, com servico, cliente, data, pago e forma, parte e taxa; abatimento com a data")
    void detailedOpenItems() {
        var outside = com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE;
        var abat = com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT;
        Attendance cut = attendance("32.90", "30.00", false);
        cut.setGuestName("Joao");
        cut.setPaymentMethod(PaymentMethod.DINHEIRO);
        cut.setReceivedAmount(new BigDecimal("32.90"));
        java.time.OffsetDateTime start = java.time.OffsetDateTime.parse("2026-12-10T14:30:00-03:00");
        cut.setStartTime(start);
        var item = mock(com.ospaulos.vupth.domain.serviceItem.model.ServiceItem.class);
        when(item.getCustomName()).thenReturn(null);
        when(item.getServiceItemType()).thenReturn(com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType.CORTE_MAQUINA);
        cut.setServiceItems(new java.util.ArrayList<>(List.of(item)));
        Attendance viaAsaas = attendance("32.90", "30.00", false);
        java.time.OffsetDateTime confirmed = java.time.OffsetDateTime.parse("2026-12-11T10:00:00-03:00");
        viaAsaas.setPaymentConfirmedAt(confirmed);

        var attendances = mock(com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository.class);
        ReflectionTestUtils.setField(service, "attendances", attendances);
        when(attendances.findAllById(any())).thenReturn(List.of(cut, viaAsaas));
        when(repository.sumOpen(professionalId, false)).thenReturn(new BigDecimal("2.90"));
        when(repository.sumOpen(professionalId, true)).thenReturn(BigDecimal.ZERO);
        when(repository.findByProfessionalIdOrderByCreatedAtDesc(professionalId)).thenReturn(List.of(
                row(cut.getId(), "7.90", outside, DebtStatus.OPEN, false),
                row(viaAsaas.getId(), "-5.00", abat, DebtStatus.OPEN, false),
                row(UUID.randomUUID(), "2.90", outside, DebtStatus.SETTLED, false),
                row(UUID.randomUUID(), "-5.00", abat, DebtStatus.PENDING, false),
                row(UUID.randomUUID(), "2.90", outside, DebtStatus.OPEN, true)));

        var items = service.debtOf(professionalId).items();
        assertThat(items).hasSize(2);
        var first = items.get(0);
        assertThat(first.serviceNames()).containsExactly(
                com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType.CORTE_MAQUINA.getDisplayName());
        assertThat(first.clientName()).isEqualTo("Joao");
        assertThat(first.attendanceAt()).isEqualTo(start);
        assertThat(first.paidAmount()).isEqualByComparingTo("32.90");
        assertThat(first.paymentMethod()).isEqualTo(PaymentMethod.DINHEIRO);
        assertThat(first.professionalShare()).isEqualByComparingTo("30.00");
        assertThat(first.appFee()).isEqualByComparingTo("7.90");
        assertThat(first.abatedAt()).isNull();
        var second = items.get(1);
        assertThat(second.origin()).isEqualTo(abat);
        assertThat(second.abatedAt()).isEqualTo(confirmed);
        assertThat(second.appFee()).isNull();

        // saldo zerado: lista vazia (abatimentos antigos tambem saem)
        when(repository.sumOpen(professionalId, false)).thenReturn(BigDecimal.ZERO);
        assertThat(service.debtOf(professionalId).items()).isEmpty();

        // sem o atendimento carregado, a linha sai so com o que a divida sabe
        ReflectionTestUtils.setField(service, "attendances", null);
        when(repository.sumOpen(professionalId, false)).thenReturn(new BigDecimal("2.90"));
        var bare = service.debtOf(professionalId).items().get(0);
        assertThat(bare.serviceNames()).isEmpty();
        assertThat(bare.appFee()).isEqualByComparingTo("7.90");
    }

    @Test
    @DisplayName("o abatimento que zera a divida a quita (some da lista); o que nao zera, nao")
    void abatementThatZeroesSettles() {
        var abat = com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT;
        Attendance a = attendance("32.90", "30.00", false);
        a.setAsaasPaymentId("pay_z");
        a.setAsaasStatus("CONFIRMED");
        when(repository.findByAttendanceIdAndOriginAndStatusIn(a.getId(), abat, List.of(DebtStatus.PENDING)))
                .thenReturn(List.of(pendingAbatement(a)));
        when(repository.sumOpen(professionalId, false)).thenReturn(BigDecimal.ZERO);
        when(repository.findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, false)).thenReturn(List.of());
        service.recordOnReceived(a, PaymentMethod.PIX);
        verify(repository).findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, false);

        Attendance b = attendance("32.90", "30.00", false);
        b.setAsaasPaymentId("pay_y");
        b.setAsaasStatus("RECEIVED");
        when(repository.findByAttendanceIdAndOriginAndStatusIn(b.getId(), abat, List.of(DebtStatus.PENDING)))
                .thenReturn(List.of(pendingAbatement(b)));
        when(repository.sumOpen(professionalId, false)).thenReturn(new BigDecimal("1.00"));
        service.recordOnReceived(b, PaymentMethod.PIX);
        verify(repository, org.mockito.Mockito.times(1)).findByProfessionalIdAndStatusAndSimulated(professionalId, DebtStatus.OPEN, false);
    }

    @Test
    @DisplayName("historico-de-dividas (DEC-348): o periodo no fuso de Brasilia, dias inclusos; soma o que nasceu, foi abatido e quitado")
    void history() {
        var outside = com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE;
        var abat = com.ospaulos.vupth.domain.debt.model.DebtOrigin.ABATEMENT;
        java.time.LocalDate day = java.time.LocalDate.of(2026, 12, 10);
        java.time.OffsetDateTime from = java.time.OffsetDateTime.parse("2026-12-10T00:00:00-03:00");
        java.time.OffsetDateTime to = java.time.OffsetDateTime.parse("2026-12-11T00:00:00-03:00");
        ProfessionalDebt born = new ProfessionalDebt(professionalId, UUID.randomUUID(), new BigDecimal("2.90"), outside, false,
                from.plusHours(9));
        ProfessionalDebt old = new ProfessionalDebt(professionalId, UUID.randomUUID(), new BigDecimal("7.90"), outside, false,
                from.minusDays(3));
        old.setStatus(DebtStatus.SETTLED);
        old.setSettledAt(from.plusHours(20));
        ProfessionalDebt abated = new ProfessionalDebt(professionalId, UUID.randomUUID(), new BigDecimal("-5.00"), abat, false,
                from.plusHours(15));
        when(repository.history(org.mockito.ArgumentMatchers.eq(professionalId), eqInstant(from), eqInstant(to))).thenReturn(List.of(abated, born, old));

        var h = service.history(professionalId, day, day);
        assertThat(h.dateFrom()).isEqualTo(day);
        assertThat(h.debtAmount()).isEqualByComparingTo("2.90");
        assertThat(h.abatedAmount()).isEqualByComparingTo("5.00");
        assertThat(h.settledAmount()).isEqualByComparingTo("7.90");
        assertThat(h.items()).hasSize(3);
        assertThat(h.items().get(2).settledAt()).isEqualTo(old.getSettledAt());

        // datas trocadas viram o periodo certo; sem datas, os ultimos 30 dias
        assertThat(service.history(professionalId, day, day.minusDays(6)).dateFrom()).isEqualTo(day.minusDays(6));
        var last30 = service.history(professionalId, null, null);
        assertThat(last30.dateFrom()).isEqualTo(last30.dateTo().minusDays(29));
    }

    private java.time.OffsetDateTime eqInstant(java.time.OffsetDateTime t) {
        return org.mockito.ArgumentMatchers.argThat(x -> x != null && x.toInstant().equals(t.toInstant()));
    }
}
