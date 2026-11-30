package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.owner.repository.OwnerRepository;
import com.ospaulos.vupth.domain.payment.service.CpfReminderService;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DEC-273: o aviso do CPF sai uma vez por dia, so com o Asaas REAL, e uma pessoa (dono e profissional) recebe um so. */
class CpfReminderServiceTest {

    private final PaymentGatewayService gateway = mock(PaymentGatewayService.class);
    private final AppSettingService settings = mock(AppSettingService.class);
    private final ProfessionalRepository professionals = mock(ProfessionalRepository.class);
    private final OwnerRepository owners = mock(OwnerRepository.class);
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private final CpfReminderService service = new CpfReminderService(gateway, settings, professionals, owners, push);

    private static ZonedDateTime at(int hour) {
        return ZonedDateTime.now(BusinessClock.zone()).withHour(hour).withMinute(0);
    }

    private static BaseUser user(String cpf) {
        BaseUser u = mock(BaseUser.class);
        when(u.getId()).thenReturn(UUID.randomUUID());
        when(u.getIsActive()).thenReturn(true);
        when(u.getCpf()).thenReturn(cpf);
        return u;
    }

    private void real(OffsetDateTime changesAt) {
        when(gateway.changesAtIfConnected()).thenReturn(Optional.of(changesAt));
        when(gateway.mode()).thenReturn("REAL");
        when(gateway.cpfLockStartsAt()).thenReturn(changesAt.atZoneSameInstant(BusinessClock.zone()).toLocalDate()
                .atStartOfDay(BusinessClock.zone()).toOffsetDateTime());
    }

    @Test
    @DisplayName("dono que tambem e profissional, sem CPF: um aviso so; quem tem CPF nao recebe; grava o dia")
    void onePersonOneReminder() {
        real(OffsetDateTime.now().plusDays(3));
        BaseUser both = user(null);
        BaseUser withCpf = user("52998224725");
        Owner owner = mock(Owner.class);
        when(owner.getBaseUser()).thenReturn(both);
        Professional asPro = mock(Professional.class);
        when(asPro.getBaseUser()).thenReturn(both);
        Professional other = mock(Professional.class);
        when(other.getBaseUser()).thenReturn(withCpf);
        when(owners.findAll()).thenReturn(List.of(owner));
        when(professionals.findAll()).thenReturn(List.of(asPro, other));

        assertThat(service.remindIfDue(at(11))).isEqualTo(1);
        verify(push, times(1)).notifyUser(eq(both.getId()), argThat(t -> t.startsWith("Informe o seu CPF até")), anyString(),
                anyMap());
        verify(push, never()).notifyUser(eq(withCpf.getId()), anyString(), anyString(), anyMap());
        verify(settings).setText(eq("cpf.reminder.last_day"), anyString(), any());
    }

    @Test
    @DisplayName("depois do prazo: o texto diz que esta travado")
    void afterDeadline_lockedText() {
        real(OffsetDateTime.now().minusDays(1));
        BaseUser u = user(" ");
        Professional p = mock(Professional.class);
        when(p.getBaseUser()).thenReturn(u);
        when(owners.findAll()).thenReturn(List.of());
        when(professionals.findAll()).thenReturn(List.of(p));

        assertThat(service.remindIfDue(at(10))).isEqualTo(1);
        verify(push).notifyUser(eq(u.getId()), eq("Informe o seu CPF para voltar a atender"), anyString(), anyMap());
    }

    @Test
    @DisplayName("ja avisou hoje, antes das 10h, sandbox ou desligado: nao manda")
    void notDue() {
        real(OffsetDateTime.now().plusDays(3));
        when(settings.text("cpf.reminder.last_day")).thenReturn(at(12).toLocalDate().toString());
        assertThat(service.remindIfDue(at(12))).isZero();

        when(settings.text("cpf.reminder.last_day")).thenReturn(null);
        assertThat(service.remindIfDue(at(9))).isZero();

        when(gateway.mode()).thenReturn("SANDBOX");
        assertThat(service.remindIfDue(at(12))).isZero();

        when(gateway.changesAtIfConnected()).thenReturn(Optional.empty());
        assertThat(service.remindIfDue(at(12))).isZero();

        verify(push, never()).notifyUser(any(), anyString(), anyString(), anyMap());
        verify(settings, never()).setText(anyString(), anyString(), any());
    }
}
