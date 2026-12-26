package com.ospaulos.vupth.unit.balance;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Direction;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Line;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Origin;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Pending;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.PendingType;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Type;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.model.CampaignType;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.establishment.exception.InvalidShowcaseFilterException;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Part;
import com.ospaulos.vupth.infrastructure.config.PaymentMode;
import com.ospaulos.vupth.domain.payment.PaymentStatus;
import com.ospaulos.vupth.domain.referral.model.ProfessionalPayment;
import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.repository.ProfessionalPaymentRepository;
import com.ospaulos.vupth.domain.referral.repository.ReferralCreditRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import org.junit.jupiter.api.BeforeEach;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEvent;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** saldo-com-filtro (BAK-13): as linhas do extrato, os totais por origem e os pendentes, sem banco. */
class ProfessionalBalanceServiceTest {

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final ProfessionalDebtRepository debts = mock(ProfessionalDebtRepository.class);
    private final ProfessionalPaymentRepository payments = mock(ProfessionalPaymentRepository.class);
    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final ReferralCreditRepository referralCredits = mock(ReferralCreditRepository.class);
    private final CouponCreditRepository couponCredits = mock(CouponCreditRepository.class);
    private final ClientPenaltyEventRepository penalties = mock(ClientPenaltyEventRepository.class);
    private final AsaasEventRepository asaasEvents = mock(AsaasEventRepository.class);
    private final ProfessionalBalanceService service = new ProfessionalBalanceService(attendances, debts, payments, campaigns,
            referralCredits, couponCredits, penalties, new PaymentMode("TEST_PIX_TOTAL"), asaasEvents);

    private final UUID pro = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 12, 15); // terca
    private final UUID bonusCampaign = UUID.randomUUID();
    private final UUID couponCampaign = UUID.randomUUID();

    private OffsetDateTime at(int dayOfMonth, int hour) {
        return ZonedDateTime.of(2026, 12, dayOfMonth, hour, 0, 0, 0, BusinessClock.zone()).toOffsetDateTime();
    }

    private Attendance cut(OffsetDateTime end, String total, String proReceives, PaymentStatus status) {
        Attendance a = mock(Attendance.class);
        when(a.getId()).thenReturn(UUID.randomUUID());
        when(a.getEndTime()).thenReturn(end);
        when(a.getTotalValue()).thenReturn(new BigDecimal(total));
        when(a.getProReceives()).thenReturn(new BigDecimal(proReceives));
        when(a.getAmountDue()).thenReturn(new BigDecimal(total));
        when(a.getEffectivePaymentStatus()).thenReturn(status);
        when(a.getGuestName()).thenReturn("Joao");
        when(a.getFitInProfessionalShare()).thenReturn(BigDecimal.ZERO);
        when(a.getFitInExtra()).thenReturn(BigDecimal.ZERO);
        return a;
    }

    private ProfessionalDebt debt(UUID attendanceId, String amount, DebtOrigin origin, DebtStatus status, OffsetDateTime created,
                                  OffsetDateTime settled) {
        ProfessionalDebt d = mock(ProfessionalDebt.class);
        when(d.getAttendanceId()).thenReturn(attendanceId);
        when(d.getAmount()).thenReturn(new BigDecimal(amount));
        when(d.getOrigin()).thenReturn(origin);
        when(d.getStatus()).thenReturn(status);
        when(d.getCreatedAt()).thenReturn(created);
        when(d.getSettledAt()).thenReturn(settled);
        return d;
    }

    private ProfessionalPayment payment(UUID campaignId, String amount, ProfessionalPayment.Type type, OffsetDateTime paidAt) {
        ProfessionalPayment p = mock(ProfessionalPayment.class);
        when(p.getCampaignId()).thenReturn(campaignId);
        when(p.getAmount()).thenReturn(new BigDecimal(amount));
        when(p.getType()).thenReturn(type);
        when(p.getPaidAt()).thenReturn(paidAt);
        return p;
    }

    private Campaign campaign(UUID id, String name, CampaignType type) {
        Campaign c = new Campaign();
        c.setId(id);
        c.setName(name);
        c.setType(type);
        return c;
    }

    private void gateway(Attendance a, String split) {
        when(a.getAsaasPaymentId()).thenReturn("pay_1");
        when(a.getAsaasStatus()).thenReturn("RECEIVED");
        when(a.getAsaasSplitAmount()).thenReturn(split == null ? null : new BigDecimal(split));
    }

    private void fine(Attendance a, String amount) {
        UUID id = a.getId();
        ClientPenaltyEvent p = mock(ClientPenaltyEvent.class);
        when(p.getChargedAttendanceId()).thenReturn(id);
        when(p.getAmount()).thenReturn(new BigDecimal(amount));
        when(penalties.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(p, mock(ClientPenaltyEvent.class)));
    }

    /** So este corte no extrato, com as dividas dadas. */
    private List<Line> only(Attendance a, ProfessionalDebt... rows) {
        when(attendances.findFinishedByProfessionalBetween(eq(pro), any(), any())).thenReturn(List.of(a));
        when(debts.findByProfessionalIdOrderByCreatedAtDesc(pro)).thenReturn(List.of(rows));
        when(payments.findByProfessionalIdOrderByPaidAtDesc(pro)).thenReturn(List.of());
        List<Line> lines = service.statement(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), null, null, null).items();
        lines.stream().filter(l -> l.parts() != null).forEach(l -> assertThat(l.parts().stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("as partes somam o pago").isEqualByComparingTo(l.paidAmount()));
        return lines;
    }

    private static List<String> parts(Line line) {
        return line.parts().stream().map(p -> p.type() + " " + p.owner() + " " + p.amount().setScale(2)).toList();
    }

    private Attendance asaas;
    private Attendance outside;

    @BeforeEach
    void setUp() {
        asaas = cut(at(14, 10), "50.00", "42.90", PaymentStatus.PAID);
        gateway(asaas, "42.90");
        outside = cut(at(13, 10), "40.00", "34.00", PaymentStatus.PAID);
        Attendance open = cut(at(14, 11), "30.00", "25.00", PaymentStatus.AWAITING_CONFIRMATION);
        when(open.getPaymentNotReceivedAt()).thenReturn(at(14, 12)); // DEC-531: sem o "nao recebi" contaria como recebido
        Attendance otherMonth = cut(at(1, 10).minusDays(2), "30.00", "25.00", PaymentStatus.PAID);
        List<Attendance> finished = List.of(asaas, outside, open, otherMonth);
        when(attendances.findFinishedByProfessionalBetween(eq(pro), any(), any())).thenReturn(finished);

        UUID outsideId = outside.getId();
        UUID asaasId = asaas.getId();
        List<ProfessionalDebt> debtRows = List.of(
                debt(outsideId, "6.00", DebtOrigin.PAID_OUTSIDE, DebtStatus.SETTLED, at(13, 10), at(16, 9)),
                debt(asaasId, "-5.00", DebtOrigin.ABATEMENT, DebtStatus.SETTLED, at(14, 10).plusMinutes(1), at(16, 9)),
                debt(UUID.randomUUID(), "3.00", DebtOrigin.PAID_OUTSIDE, DebtStatus.OPEN, at(16, 12), null));
        when(debts.findByProfessionalIdOrderByCreatedAtDesc(pro)).thenReturn(debtRows);
        when(debts.sumOpen(pro, false)).thenReturn(new BigDecimal("3.00"));

        List<ProfessionalPayment> paymentRows = List.of(
                payment(bonusCampaign, "40.00", ProfessionalPayment.Type.PAYMENT, at(15, 9)),
                payment(bonusCampaign, "10.00", ProfessionalPayment.Type.REVERSAL, at(15, 18)),
                payment(couponCampaign, "7.00", ProfessionalPayment.Type.PAYMENT, at(16, 11)));
        when(payments.findByProfessionalIdOrderByPaidAtDesc(pro)).thenReturn(paymentRows);
        when(campaigns.findAllById(anyList())).thenReturn(List.of(
                campaign(bonusCampaign, "Verao 2026", CampaignType.REFERRAL_BONUS),
                campaign(couponCampaign, "Cupom Natal", CampaignType.DISCOUNT)));

        ReferralCredit locked = new ReferralCredit(bonusCampaign, UUID.randomUUID(), UUID.randomUUID(), pro, null,
                new BigDecimal("40.00"), at(10, 9), false);
        ReferralCredit test = new ReferralCredit(bonusCampaign, UUID.randomUUID(), UUID.randomUUID(), pro, null,
                new BigDecimal("99.00"), at(10, 9), true);
        when(referralCredits.findByBeneficiaryIdOrderByCreatedAtDesc(pro)).thenReturn(List.of(locked, test));
        when(couponCredits.findByBeneficiaryIdOrderByCreatedAtDesc(pro)).thenReturn(List.of(
                new CouponCredit(couponCampaign, UUID.randomUUID(), pro, new BigDecimal("4.00"), at(17, 9))));
    }

    @Test
    @DisplayName("extrato: corte pelo Asaas com a parte dele, corte por fora com o valor cheio, o abatimento e parte do corte (sem linha), o acerto sai, bonificacao e estorno, cupom e servico; pagamento em aberto e outro mes ficam de fora")
    void statementLines() {
        var st = service.statement(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), null, null, null);

        assertThat(st.items()).extracting(Line::type).containsExactly(
                Type.COUPON_REFUND, Type.DEBT_SETTLED, Type.BONUS_REVERSAL, Type.BONUS, Type.CUT, Type.CUT);
        Line asaasCut = st.items().get(4);
        assertThat(asaasCut.amount()).as("42,90 menos 5,00 abatidos").isEqualByComparingTo("37.90");
        assertThat(asaasCut.clientFirstName()).isEqualTo("Joao");
        assertThat(st.items().get(5).amount()).as("por fora: o valor cheio").isEqualByComparingTo("40.00");
        assertThat(st.items().get(1).amount()).as("acerto: 6 menos 5 abatidos").isEqualByComparingTo("1.00");
        assertThat(st.items().get(1).direction()).isEqualTo(Direction.OUT);
        assertThat(st.items().get(1).professionalAmount()).as("so o corte tem partes").isNull();
        assertThat(st.items().get(0).origin()).as("DEC-400: cupom e servico").isEqualTo(Origin.SERVICE);
        assertThat(st.items().get(3).campaignName()).isEqualTo("Verao 2026");
        assertThat(st.total()).isEqualTo(6);
    }

    @Test
    @DisplayName("saldo do periodo: servicos = cortes + cupom − abatimento − acerto; bonificacao = paga − estorno; o filtro de origem escolhe o total")
    void balanceByOrigin() {
        var all = service.balance(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), null);
        // 42,90 + 40,00 + 7,00 − 5,00 − 1,00 = 83,90; 40 − 10 = 30
        assertThat(all.services()).isEqualByComparingTo("83.90");
        assertThat(all.bonus()).isEqualByComparingTo("30.00");
        assertThat(all.balance()).isEqualByComparingTo("113.90");
        // DEC-479: os totais prontos; o a receber de servicos e o reembolso do cupom, e o de bonificacao, o premio travado
        assertThat(all.servicesToReceive()).isEqualByComparingTo("4.00");
        assertThat(all.bonusToReceive()).isEqualByComparingTo("40.00");
        assertThat(all.servicesTotal()).isEqualByComparingTo("87.90");
        assertThat(all.bonusTotal()).isEqualByComparingTo("70.00");
        assertThat(all.net()).as("44,00 a receber - 3,00 a pagar").isEqualByComparingTo("41.00");
        assertThat(all.servicesToReceive().add(all.bonusToReceive())).isEqualByComparingTo(all.toReceive());
        assertThat(service.balance(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), Origin.BONUS).balance())
                .isEqualByComparingTo("30.00");
        assertThat(service.statement(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), Origin.BONUS, 0, 20).items())
                .allMatch(l -> l.origin() == Origin.BONUS).hasSize(2);
    }

    @Test
    @DisplayName("pendentes: premio travado sem data, cupom a pagar na quarta depois do domingo, premio de teste fora, divida aberta a pagar; nao seguem o periodo")
    void pending() {
        var b = service.balance(pro, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31), null);

        assertThat(b.pending()).extracting(Pending::type)
                .containsExactly(PendingType.BONUS, PendingType.COUPON_REFUND, PendingType.DEBT);
        assertThat(b.pending().get(0).status()).isEqualTo("LOCKED");
        assertThat(b.pending().get(0).expectedOn()).isNull();
        assertThat(b.pending().get(1).expectedOn()).as("quinta 17/12 fecha no domingo 20, paga na quarta 23").isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(b.toReceive()).isEqualByComparingTo("44.00");
        assertThat(b.toPay()).isEqualByComparingTo("3.00");
        assertThat(b.pendingCount()).isEqualTo(3);
        assertThat(b.balance()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("DEC-531: concluido sem resposta entra no extrato, com o valor cheio; o nao recebi e o Pix do app nao pago vao para o a receber, com o cliente")
    void receivedUnlessNotReceived() {
        Attendance silent = cut(at(14, 11), "30.00", "25.00", PaymentStatus.PENDING);
        assertThat(only(silent)).singleElement().satisfies(l -> {
            assertThat(l.amount()).isEqualByComparingTo("30.00");
            assertThat(l.paidOutside()).isTrue();
        });

        Attendance refused = cut(at(14, 12), "40.00", "34.00", PaymentStatus.PENDING);
        when(refused.getPaymentNotReceivedAt()).thenReturn(at(14, 13));
        assertThat(only(refused)).isEmpty();
        Attendance pix = cut(at(14, 13), "50.00", "42.90", PaymentStatus.PENDING);
        gateway(pix, "42.90");
        when(pix.getAsaasStatus()).thenReturn("PENDING");
        assertThat(only(pix)).isEmpty();

        List.of(silent, refused, pix).forEach(a -> when(a.getStatus())
                .thenReturn(com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED));
        when(attendances.findOpenPaymentsOfProfessional(pro)).thenReturn(List.of(silent, refused, pix));
        var b = service.balance(pro, day, day, null);
        assertThat(b.pending()).filteredOn(p -> p.type() == PendingType.ATTENDANCE).satisfiesExactly(
                p -> {
                    assertThat(p.amount()).isEqualByComparingTo("40.00");
                    assertThat(p.status()).isEqualTo("CLIENT_OWES");
                    assertThat(p.clientFirstName()).isEqualTo("Joao");
                },
                p -> assertThat(p.amount()).as("pelo app, so a parte dele").isEqualByComparingTo("42.90"));
        assertThat(b.servicesToReceive()).as("40,00 + 42,90 + cupom 4,00").isEqualByComparingTo("86.90");
    }

    @Test
    @DisplayName("DEC-404: o ganho de segunda a domingo e pago na quarta seguinte")
    void payoutWednesday() {
        assertThat(ProfessionalBalanceService.payoutWednesday(at(14, 0))).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(ProfessionalBalanceService.payoutWednesday(at(20, 23))).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(ProfessionalBalanceService.payoutWednesday(at(21, 0))).isEqualTo(LocalDate.of(2026, 12, 30));
    }

    @Test
    @DisplayName("periodo: sem datas, o mes corrente; datas trocadas se invertem; pagina fora da faixa e 422")
    void periodAndPage() {
        var p = ProfessionalBalanceService.Period.of(null, null);
        assertThat(p.from()).isEqualTo(BusinessClock.today().withDayOfMonth(1));
        assertThat(p.to().getMonth()).isEqualTo(BusinessClock.today().getMonth());
        assertThat(ProfessionalBalanceService.Period.of(day, day.minusDays(3)).from()).isEqualTo(day.minusDays(3));
        assertThatThrownBy(() -> service.statement(pro, null, null, null, 0, 101))
                .isInstanceOf(InvalidShowcaseFilterException.class);
        assertThat(service.statement(pro, day.withDayOfMonth(1), day.withDayOfMonth(31), null, 1, 5).items()).hasSize(1);
    }

    @Test
    @DisplayName("DEC-410, por fora com multa: a linha mostra 37,90; 30,00 dele, taxa 2,90 e multa 5,00 do app")
    void partsOutsideWithFine() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        when(a.getReceivedAmount()).thenReturn(new BigDecimal("37.90"));
        fine(a, "5.00");
        Line l = only(a, debt(a.getId(), "7.90", DebtOrigin.PAID_OUTSIDE, DebtStatus.OPEN, at(14, 10), null)).get(0);
        assertThat(l.paidOutside()).isTrue();
        assertThat(l.amount()).isEqualByComparingTo("37.90");
        assertThat(parts(l)).containsExactly("SERVICE PROFESSIONAL 30.00", "APP_FEE APP 2.90", "PENALTY APP 5.00");
        assertThat(l.professionalAmount()).isEqualByComparingTo("30.00");
        assertThat(l.appAmount()).isEqualByComparingTo("7.90");
        assertThat(l.discount()).isNull();
    }

    @Test
    @DisplayName("DEC-411, sem gateway: tudo e dele, com a multa, sem parte do app; no SPLIT_PIX a multa foi direto ao app; valor digitado abaixo: so a taxa")
    void partsOutsideOtherCases() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        fine(a, "5.00");
        assertThat(parts(only(a).get(0))).containsExactly("SERVICE PROFESSIONAL 37.90");

        var splitPix = new ProfessionalBalanceService(attendances, debts, payments, campaigns, referralCredits, couponCredits,
                penalties, new PaymentMode("SPLIT_PIX"), asaasEvents);
        assertThat(splitPix.statement(pro, day, day, null, null, null).items()).isEmpty();
        assertThat(splitPix.statement(pro, day.minusDays(1), day, null, null, null).items().get(0).paidAmount())
                .isEqualByComparingTo("32.90");

        when(a.getReceivedAmount()).thenReturn(new BigDecimal("32.90"));
        assertThat(parts(only(a, debt(a.getId(), "2.90", DebtOrigin.PAID_OUTSIDE, DebtStatus.OPEN, at(14, 10), null)).get(0)))
                .containsExactly("SERVICE PROFESSIONAL 30.00", "APP_FEE APP 2.90");
        assertThat(parts(only(a, debt(a.getId(), "2.90", DebtOrigin.PAID_OUTSIDE, DebtStatus.WAIVED, at(14, 10), null)).get(0)))
                .as("divida perdoada: ele ficou com tudo").containsExactly("SERVICE PROFESSIONAL 32.90");
    }

    @Test
    @DisplayName("DEC-409, pelo app com multa e divida: pagou 37,90 e recebeu 25,00; abatida a parte inteira, a linha fica com 0,00")
    void partsGateway() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        gateway(a, "30.00");
        fine(a, "5.00");
        Line l = only(a, debt(a.getId(), "-5.00", DebtOrigin.ABATEMENT, DebtStatus.OPEN, at(14, 10), null)).get(0);
        assertThat(l.paidOutside()).isFalse();
        assertThat(l.amount()).isEqualByComparingTo("25.00");
        assertThat(l.paidAmount()).isEqualByComparingTo("37.90");
        assertThat(parts(l)).containsExactly("SERVICE PROFESSIONAL 25.00", "APP_FEE APP 2.90", "PENALTY APP 5.00", "DEBT_ABATEMENT APP 5.00");

        Attendance small = cut(at(14, 10), "7.90", "5.00", PaymentStatus.PAID);
        gateway(small, "5.00");
        Line all = only(small, debt(small.getId(), "-5.00", DebtOrigin.ABATEMENT, DebtStatus.OPEN, at(14, 10), null)).get(0);
        assertThat(all.amount()).isEqualByComparingTo("0");
        assertThat(parts(all)).containsExactly("APP_FEE APP 2.90", "DEBT_ABATEMENT APP 5.00");
    }

    @Test
    @DisplayName("com cupom de 10: pelo app entra so o split (20,91) e por fora o recebido (22,90); o reembolso entra depois, uma vez so")
    void couponIsNotCountedTwice() {
        Attendance app = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        when(app.getAmountDue()).thenReturn(new BigDecimal("22.90"));
        when(app.getDiscount()).thenReturn(new BigDecimal("10.00"));
        gateway(app, "20.91");
        Line l = only(app).get(0);
        assertThat(l.amount()).isEqualByComparingTo("20.91");
        assertThat(l.discount()).isEqualByComparingTo("10.00");
        assertThat(parts(l)).containsExactly("SERVICE PROFESSIONAL 20.91", "APP_FEE APP 1.99");

        Attendance cash = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        when(cash.getAmountDue()).thenReturn(new BigDecimal("22.90"));
        assertThat(only(cash).get(0).amount()).isEqualByComparingTo("22.90");
        when(cash.getReceivedAmount()).thenReturn(new BigDecimal("27.90"));
        fine(cash, "5.00");
        assertThat(parts(only(cash, debt(cash.getId(), "5.00", DebtOrigin.PAID_OUTSIDE, DebtStatus.OPEN, at(14, 10), null)).get(0)))
                .containsExactly("SERVICE PROFESSIONAL 22.90", "PENALTY APP 5.00");
    }

    @Test
    @DisplayName("nao entra: cobranca do Asaas sem split e corte estornado; cobranca aberta paga em dinheiro e por fora; servico antigo, tudo dele")
    void whoReceived() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        gateway(a, null);
        assertThat(only(a)).isEmpty();
        gateway(a, "0.00");
        assertThat(only(a)).isEmpty();

        when(a.getPaymentMarkedBy()).thenReturn(pro);
        assertThat(only(a).get(0).paidOutside()).isTrue();

        when(a.getEffectivePaymentStatus()).thenReturn(PaymentStatus.REFUNDED);
        assertThat(only(a)).isEmpty();

        Attendance legacy = cut(at(14, 10), "32.90", "30.00", null);
        when(legacy.getProReceives()).thenReturn(null);
        assertThat(parts(only(legacy).get(0))).containsExactly("SERVICE PROFESSIONAL 32.90");
    }

    @Test
    @DisplayName("pelo app, cupom e multa juntos: a multa cobre parte do desconto, e as partes somam o que o cliente pagou")
    void couponAndFine() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        fine(a, "5.00");
        when(a.getAmountDue()).thenReturn(new BigDecimal("22.90"));
        gateway(a, "25.91");
        assertThat(parts(only(a).get(0))).containsExactly("SERVICE PROFESSIONAL 25.91", "APP_FEE APP 1.99");

        when(a.getAmountDue()).thenReturn(new BigDecimal("29.90"));
        gateway(a, "30.00");
        Line l = only(a).get(0);
        assertThat(l.paidAmount()).isEqualByComparingTo("34.90");
        assertThat(parts(l)).containsExactly("SERVICE PROFESSIONAL 30.00", "APP_FEE APP 2.90", "PENALTY APP 2.00");
    }

    @Test
    @DisplayName("pelo app, encaixe com adicional de 10: metade dele vai junto ao profissional e metade ao app")
    void fitIn() {
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        when(a.getAmountDue()).thenReturn(new BigDecimal("42.90"));
        when(a.getFitInExtra()).thenReturn(new BigDecimal("10.00"));
        when(a.getFitInProfessionalShare()).thenReturn(new BigDecimal("5.00"));
        fine(a, "5.00");
        gateway(a, "35.00");
        assertThat(parts(only(a).get(0))).containsExactly("SERVICE PROFESSIONAL 35.00", "APP_FEE APP 7.90", "PENALTY APP 5.00");
    }

    private AsaasEvent splitCancelled(String reference, OffsetDateTime when) {
        AsaasEvent e = new AsaasEvent();
        e.setEvent("PAYMENT_SPLIT_CANCELLED");
        e.setPaymentId("pay_1");
        e.setExternalReference(reference);
        e.setReceivedAt(when);
        return e;
    }

    @Test
    @DisplayName("DEC-415: o Asaas cancelou o split — o corte fica e sai o que tinha entrado (25,00, ja sem o abatimento), com o motivo, uma vez")
    void splitCancelledByAsaas() {
        var professional = mock(com.ospaulos.vupth.domain.professional.model.Professional.class);
        when(professional.getId()).thenReturn(pro);
        Attendance a = cut(at(14, 10), "32.90", "30.00", PaymentStatus.PAID);
        when(a.getProfessional()).thenReturn(professional);
        when(a.getStatus()).thenReturn(com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED);
        gateway(a, "30.00");
        String id = a.getId().toString();
        when(asaasEvents.findByEventAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(
                eq("PAYMENT_SPLIT_CANCELLED"), any(), any())).thenReturn(List.of(splitCancelled(null, at(15, 8)),
                splitCancelled("teste-do-admin", at(15, 8)), splitCancelled(id, at(15, 9)), splitCancelled(id, at(15, 11))));
        when(attendances.findAllById(any())).thenReturn(List.of(a));
        ProfessionalDebt abatement = debt(a.getId(), "-5.00", DebtOrigin.ABATEMENT, DebtStatus.OPEN, at(14, 10), null);

        List<Line> lines = only(a, abatement);
        assertThat(lines).hasSize(2);
        Line out = lines.get(0);
        assertThat(out.type()).isEqualTo(ProfessionalBalanceService.Type.SPLIT_CANCELED);
        assertThat(out.direction()).isEqualTo(ProfessionalBalanceService.Direction.OUT);
        assertThat(out.amount()).isEqualByComparingTo("25.00");
        assertThat(out.reason()).isEqualTo("cancelada pelo próprio Asaas");
        assertThat(out.date()).isEqualTo(at(15, 9));
        assertThat(out.attendanceId()).isEqualTo(a.getId());
        assertThat(out.parts()).isNull();
        assertThat(lines.get(1).amount()).isEqualByComparingTo("25.00");
        assertThat(lines.get(1).reason()).isNull();

        // estornado, de outra cobranca ou de outro profissional: sem saida
        when(a.getEffectivePaymentStatus()).thenReturn(PaymentStatus.REFUNDED);
        assertThat(only(a)).isEmpty();
        when(a.getEffectivePaymentStatus()).thenReturn(PaymentStatus.PAID);
        when(a.getAsaasPaymentId()).thenReturn("pay_2");
        assertThat(only(a)).hasSize(1);
        when(a.getAsaasPaymentId()).thenReturn("pay_1");
        when(professional.getId()).thenReturn(UUID.randomUUID());
        assertThat(only(a)).hasSize(1);
    }
}
