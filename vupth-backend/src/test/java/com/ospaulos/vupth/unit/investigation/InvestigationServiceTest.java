package com.ospaulos.vupth.unit.investigation;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.investigation.InvestigationResolution;
import com.ospaulos.vupth.domain.investigation.InvestigationResolutionRepository;
import com.ospaulos.vupth.domain.investigation.InvestigationService;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Item;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Status;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Type;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.shared.PeriodTooLongException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEvent;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEventRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** eventos-para-investigar (DEC-416): os cinco tipos, sem repetir, e o "marcar como resolvido". */
class InvestigationServiceTest {

    private final AsaasEventRepository events = mock(AsaasEventRepository.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final InvestigationResolutionRepository resolutions = mock(InvestigationResolutionRepository.class);
    private final InvestigationService service = new InvestigationService(events, attendances, resolutions);
    private final OffsetDateTime base = OffsetDateTime.parse("2026-12-18T12:00:00Z");
    private final List<Attendance> known = new ArrayList<>();

    private Attendance attendance(String paymentId, String split) {
        Attendance a = mock(Attendance.class);
        Professional p = mock(Professional.class);
        when(p.getId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn("Beto");
        when(a.getId()).thenReturn(UUID.randomUUID());
        when(a.getProfessional()).thenReturn(p);
        when(a.getAsaasPaymentId()).thenReturn(paymentId);
        when(a.getAsaasStatus()).thenReturn("RECEIVED");
        when(a.getAsaasSplitAmount()).thenReturn(split == null ? null : new BigDecimal(split));
        known.add(a);
        when(attendances.findAllById(any())).thenReturn(known);
        return a;
    }

    private AsaasEvent event(String name, String paymentId, Attendance a, int hour) {
        AsaasEvent e = new AsaasEvent();
        e.setEvent(name);
        e.setPaymentId(paymentId);
        e.setExternalReference(a == null ? "teste-do-admin" : a.getId().toString());
        e.setValue(new BigDecimal("32.90"));
        e.setReceivedAt(base.plusHours(hour));
        return e;
    }

    private void direct(AsaasEvent... list) {
        when(events.findByEventInAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(any(), any(), any()))
                .thenReturn(List.of(list));
    }

    private void paid(AsaasEvent... list) {
        when(events.findStrangePaid(any(), any(), any())).thenReturn(List.of(list));
    }

    private List<Item> all() {
        return service.list(null, null, null, null, null, null).items();
    }

    @Test
    @DisplayName("os avisos do Asaas: um por tipo e cobranca, o primeiro aviso, da mais nova a mais antiga; sem atendimento, sem profissional")
    void fromEvents() {
        Attendance a = attendance("pay_1", "30.00");
        direct(event("PAYMENT_SPLIT_DIVERGENCE_BLOCK", "pay_1", a, 1), event("PAYMENT_SPLIT_CANCELLED", "pay_1", a, 2),
                event("PAYMENT_SPLIT_CANCELLED", "pay_1", a, 5), event("PAYMENT_CHARGEBACK_REQUESTED", "pay_9", null, 3),
                event("PAYMENT_SPLIT_CANCELLED", null, a, 4));

        List<Item> items = all();

        assertThat(items).extracting(Item::type).containsExactly(Type.CHARGEBACK, Type.SPLIT_CANCELED, Type.SPLIT_BLOCKED);
        assertThat(items.get(0).professionalId()).isNull();
        assertThat(items.get(0).attendanceId()).isNull();
        Item split = items.get(1);
        assertThat(split.date()).isEqualTo(base.plusHours(2));
        assertThat(split.amount()).isEqualByComparingTo("32.90");
        assertThat(split.professionalAmount()).isEqualByComparingTo("30.00");
        assertThat(split.professionalName()).isEqualTo("Beto");
        assertThat(split.attendanceId()).isEqualTo(a.getId());
        assertThat(split.status()).isEqualTo(Status.OPEN);
        assertThat(split.reason()).isNotBlank();
    }

    @Test
    @DisplayName("as cobrancas pagas: sem a parte do profissional ou paga duas vezes; normal, estornada ou de outra cobranca nao entra")
    void fromPaidCharges() {
        Attendance noSplit = attendance("pay_1", null);
        Attendance zero = attendance("pay_2", "0.00");
        Attendance twice = attendance("pay_3", "30.00");
        when(twice.getPaymentMarkedBy()).thenReturn(UUID.randomUUID());
        Attendance fine = attendance("pay_4", "30.00");
        Attendance refunded = attendance("pay_5", null);
        when(refunded.getRefundedAt()).thenReturn(base);
        Attendance refunding = attendance("pay_6", null);
        when(refunding.getAsaasStatus()).thenReturn("REFUND_REQUESTED");
        Attendance other = attendance("pay_7", null);
        paid(event("PAYMENT_CONFIRMED", "pay_1", noSplit, 1), event("PAYMENT_RECEIVED", "pay_1", noSplit, 2),
                event("PAYMENT_RECEIVED", "pay_2", zero, 3), event("PAYMENT_RECEIVED", "pay_3", twice, 4),
                event("PAYMENT_RECEIVED", "pay_4", fine, 5), event("PAYMENT_RECEIVED", "pay_5", refunded, 6),
                event("PAYMENT_RECEIVED", "pay_6", refunding, 7), event("PAYMENT_RECEIVED", "pay_x", other, 8),
                event("PAYMENT_RECEIVED", "pay_y", null, 9));

        assertThat(all()).extracting(i -> i.paymentId() + " " + i.type())
                .containsExactly("pay_3 PAID_TWICE", "pay_2 CHARGE_WITHOUT_SPLIT", "pay_1 CHARGE_WITHOUT_SPLIT");
        assertThat(service.list(null, null, Type.PAID_TWICE, null, null, null).total()).isEqualTo(1);
        var page = service.list(null, null, null, null, 1, 2);
        assertThat(page.total()).isEqualTo(3);
        assertThat(page.items()).hasSize(1);
    }

    @Test
    @DisplayName("marcar como resolvido: grava quem, quando e a nota; de novo nao regrava; o filtro separa abertas e resolvidas")
    void resolves() {
        Attendance a = attendance("pay_1", "30.00");
        AsaasEvent e = event("PAYMENT_SPLIT_CANCELLED", "pay_1", a, 1);
        when(events.findByPaymentIdOrderByReceivedAtAsc("pay_1")).thenReturn(List.of(e));
        when(resolutions.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        UUID admin = UUID.randomUUID();

        Item done = service.resolve(Type.SPLIT_CANCELED, "pay_1", "  falei com o Asaas ", admin);
        assertThat(done.status()).isEqualTo(Status.RESOLVED);
        assertThat(done.resolvedBy()).isEqualTo(admin);
        assertThat(done.resolvedAt()).isNotNull();
        assertThat(done.note()).isEqualTo("falei com o Asaas");

        when(resolutions.findByPaymentIdIn(any())).thenReturn(List.of(
                new InvestigationResolution("SPLIT_CANCELED", "pay_1", null, admin, base)));
        assertThat(service.resolve(Type.SPLIT_CANCELED, "pay_1", "outra", UUID.randomUUID()).resolvedAt()).isEqualTo(base);
        verify(resolutions, times(1)).saveAndFlush(any());

        direct(e);
        assertThat(service.list(null, null, null, Status.OPEN, null, null).items()).isEmpty();
        assertThat(service.list(null, null, null, Status.RESOLVED, null, null).items()).hasSize(1);
    }

    @Test
    @DisplayName("ocorrencia que nao existe: 404; periodo invertido ou acima de 366 dias: recusado")
    void refuses() {
        when(events.findByPaymentIdOrderByReceivedAtAsc("pay_1")).thenReturn(List.of());
        assertThatThrownBy(() -> service.resolve(Type.CHARGEBACK, "pay_1", null, UUID.randomUUID()))
                .isInstanceOfSatisfying(AsaasException.class, e -> assertThat(e.getCode()).isEqualTo("INVESTIGATION_NOT_FOUND"));
        verify(resolutions, never()).saveAndFlush(any());
        LocalDate day = LocalDate.of(2026, 12, 18);
        assertThatThrownBy(() -> service.list(day, day.minusDays(1), null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(day.minusDays(366), day, null, null, null, null)).isInstanceOf(PeriodTooLongException.class);
        assertThat(service.list(day.minusDays(365), day, null, null, null, null).total()).isZero();
        assertThat(service.list(null, day, null, null, null, null).from()).isEqualTo(day.minusDays(29));
    }
}
