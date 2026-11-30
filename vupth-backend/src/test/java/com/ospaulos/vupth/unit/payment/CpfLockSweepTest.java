package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.payment.service.CpfLockSweep;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DEC-273: na trava, os agendados da loja ou do profissional sem CPF sao cancelados sem multa, com push; uma vez por virada. */
class CpfLockSweepTest {

    private final PaymentGatewayService gateway = mock(PaymentGatewayService.class);
    private final AppSettingService settings = mock(AppSettingService.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private final CpfLockSweep sweep = new CpfLockSweep(gateway, settings, attendances, attendanceService, push);
    private final OffsetDateTime starts = OffsetDateTime.now().minusHours(2);

    private static BaseUser user(String cpf) {
        BaseUser u = mock(BaseUser.class);
        when(u.getId()).thenReturn(UUID.randomUUID());
        when(u.getCpf()).thenReturn(cpf);
        return u;
    }

    private static Attendance intention(String ownerCpf, String proCpf) {
        Owner owner = mock(Owner.class);
        BaseUser ownerUser = user(ownerCpf);
        when(owner.getBaseUser()).thenReturn(ownerUser);
        Establishment e = mock(Establishment.class);
        when(e.getOwner()).thenReturn(owner);
        when(e.getId()).thenReturn(UUID.randomUUID());
        when(e.getName()).thenReturn("Barbearia X");
        Professional p = mock(Professional.class);
        BaseUser proUser = user(proCpf);
        when(p.getBaseUser()).thenReturn(proUser);
        Client c = mock(Client.class);
        when(c.getId()).thenReturn(UUID.randomUUID());
        Attendance a = mock(Attendance.class);
        when(a.getId()).thenReturn(UUID.randomUUID());
        when(a.getEstablishment()).thenReturn(e);
        when(a.getProfessional()).thenReturn(p);
        when(a.getClient()).thenReturn(c);
        return a;
    }

    @Test
    @DisplayName("loja sem CPF e profissional sem CPF: cancela os dois com o motivo certo; quem tem CPF fica")
    void cancelsLockedOnly() {
        when(gateway.cpfLockStartsAt()).thenReturn(starts);
        when(gateway.cpfRequired()).thenReturn(true);
        Attendance store = intention(null, "52998224725");
        Attendance pro = intention("52998224725", null);
        Attendance ok = intention("52998224725", "52998224725");
        when(attendances.findIntentionsFrom(starts)).thenReturn(List.of(store, pro, ok));

        assertThat(sweep.sweepIfDue()).isEqualTo(2);
        verify(attendanceService).cancelIntentionWithoutFine(store);
        verify(attendanceService).cancelIntentionWithoutFine(pro);
        verify(attendanceService, never()).cancelIntentionWithoutFine(ok);
        verify(push).notifyUser(eq(store.getClient().getId()), eq("Loja indisponível"), anyString(),
                argThat((Map<String, Object> m) -> "STORE_UNAVAILABLE".equals(m.get("reason"))
                        && "ENTRY_CANCELLED_UNAVAILABLE".equals(m.get("type"))));
        verify(push).notifyUser(eq(pro.getClient().getId()), eq("Profissional indisponível"), anyString(),
                argThat((Map<String, Object> m) -> "PROFESSIONAL_UNAVAILABLE".equals(m.get("reason"))));
        verify(settings).setText(eq("cpf.lock.swept_for"), eq(starts.toString()), any());
    }

    @Test
    @DisplayName("ja varrida nesta virada, trava ainda nao vale ou sem Asaas REAL: nada")
    void notDue() {
        when(gateway.cpfLockStartsAt()).thenReturn(starts);
        when(gateway.cpfRequired()).thenReturn(true);
        when(settings.text("cpf.lock.swept_for")).thenReturn(starts.toString());
        assertThat(sweep.sweepIfDue()).isZero();

        when(settings.text("cpf.lock.swept_for")).thenReturn(null);
        when(gateway.cpfRequired()).thenReturn(false);
        assertThat(sweep.sweepIfDue()).isZero();

        when(gateway.cpfLockStartsAt()).thenReturn(null);
        assertThat(sweep.sweepIfDue()).isZero();

        verify(attendanceService, never()).cancelIntentionWithoutFine(any());
        verify(push, never()).notifyUser(any(), anyString(), anyString(), anyMap());
    }
}
