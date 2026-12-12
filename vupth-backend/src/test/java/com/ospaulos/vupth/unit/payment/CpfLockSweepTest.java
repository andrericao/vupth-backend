package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.payment.service.CpfLock;
import com.ospaulos.vupth.domain.payment.service.CpfLockSweep;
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

/** DEC-273: com a trava valendo, de manha os agendados do dia da loja ou do profissional sem CPF sao avisados e cancelados sem multa. */
class CpfLockSweepTest {

    private final CpfLock cpfLock = mock(CpfLock.class);
    private final AppSettingService settings = mock(AppSettingService.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private final CpfLockSweep sweep = new CpfLockSweep(cpfLock, settings, attendances, attendanceService, push);
    private final java.time.ZonedDateTime morning = java.time.ZonedDateTime.now(
            com.ospaulos.vupth.domain.shared.BusinessClock.zone()).withHour(8).withMinute(0);
    private final OffsetDateTime dayStart = morning.toLocalDate().atStartOfDay(morning.getZone()).toOffsetDateTime();

    private static BaseUser user(String cpf) {
        BaseUser u = mock(BaseUser.class);
        when(u.getId()).thenReturn(UUID.randomUUID());
        when(u.getCpf()).thenReturn(cpf);
        return u;
    }

    private Attendance intention(String ownerCpf, String proCpf) {
        return intention(ownerCpf, proCpf, dayStart.plusHours(15));
    }

    /** DEC-327: o CpfLock decide pelo prazo de cada pessoa; aqui, sem CPF = prazo vencido. */
    private Attendance locked(String ownerCpf, String proCpf, OffsetDateTime at) {
        Attendance a = intention(ownerCpf, proCpf, at);
        when(cpfLock.storeLocked(a.getEstablishment())).thenReturn(ownerCpf == null);
        when(cpfLock.professionalLocked(a.getProfessional())).thenReturn(proCpf == null);
        return a;
    }

    private static Attendance intention(String ownerCpf, String proCpf, OffsetDateTime at) {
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
        when(a.getDesiredTime()).thenReturn(at);
        return a;
    }

    @Test
    @DisplayName("de manha: loja e profissional sem CPF avisados e cancelados com o motivo certo; quem tem CPF e o de amanha ficam")
    void cancelsLockedOnly() {
        when(cpfLock.active()).thenReturn(true);
        Attendance store = locked(null, "52998224725", dayStart.plusHours(15));
        Attendance pro = locked("52998224725", null, dayStart.plusHours(15));
        Attendance ok = locked("52998224725", "52998224725", dayStart.plusHours(15));
        Attendance tomorrow = locked(null, null, dayStart.plusDays(1).plusHours(10));
        when(attendances.findIntentionsFrom(dayStart)).thenReturn(List.of(store, pro, ok, tomorrow));

        assertThat(sweep.sweepIfDue(morning)).isEqualTo(2);
        verify(attendanceService, never()).cancelIntentionWithoutFine(tomorrow);
        verify(attendanceService).cancelIntentionWithoutFine(store);
        verify(attendanceService).cancelIntentionWithoutFine(pro);
        verify(attendanceService, never()).cancelIntentionWithoutFine(ok);
        verify(push).notifyUser(eq(store.getClient().getId()), eq("Loja indisponível"), anyString(),
                argThat((Map<String, Object> m) -> "STORE_UNAVAILABLE".equals(m.get("reason"))
                        && "ENTRY_CANCELLED_UNAVAILABLE".equals(m.get("type"))));
        verify(push).notifyUser(eq(pro.getClient().getId()), eq("Profissional indisponível"), anyString(),
                argThat((Map<String, Object> m) -> "PROFESSIONAL_UNAVAILABLE".equals(m.get("reason"))));
        verify(settings).setText(eq("cpf.lock.swept_day"), eq(morning.toLocalDate().toString()), any());
    }

    @Test
    @DisplayName("dia ja avisado, antes das 7h ou trava sem valer: nada")
    void notDue() {
        when(cpfLock.active()).thenReturn(true);
        when(settings.text("cpf.lock.swept_day")).thenReturn(morning.toLocalDate().toString());
        assertThat(sweep.sweepIfDue(morning)).isZero();

        when(settings.text("cpf.lock.swept_day")).thenReturn(null);
        assertThat(sweep.sweepIfDue(morning.withHour(6))).isZero();

        when(cpfLock.active()).thenReturn(false);
        assertThat(sweep.sweepIfDue(morning)).isZero();

        verify(attendanceService, never()).cancelIntentionWithoutFine(any());
        verify(push, never()).notifyUser(any(), anyString(), anyString(), anyMap());
    }
}
