package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException;
import com.ospaulos.vupth.domain.payment.service.AccountCompleteGate;
import com.ospaulos.vupth.domain.payment.service.GatewayNoticeNotifier;
import com.ospaulos.vupth.domain.payment.service.PaymentAccountService;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** virada-do-gateway (DEC-163/164): aviso de 7 dias ao ligar o Asaas REAL, a regra so muda no fim do prazo e o CPF barra a abertura. */
class GatewayTurnaroundTest {

    private static final String REAL = "https://api.asaas.com/v3";
    private static final String SANDBOX = "https://api-sandbox.asaas.com/v3";

    private final AsaasClient client = mock(AsaasClient.class);
    private final AppSettingService settings = mock(AppSettingService.class);
    private final GatewayNoticeNotifier notifier = mock(GatewayNoticeNotifier.class);

    private PaymentGatewayService gateway(String url, boolean flag, String connectedAt) {
        when(settings.flag(AppSettingService.ASAAS_CONNECTED, false)).thenReturn(flag);
        when(settings.text(PaymentGatewayService.CONNECTED_AT)).thenReturn(connectedAt);
        PaymentGatewayService g = new PaymentGatewayService(new AsaasProperties("k", url, ""), client, settings,
                mock(PaymentAccountService.class));
        ReflectionTestUtils.setField(g, "noticeNotifier", notifier);
        return g;
    }

    @Test
    @DisplayName("ligar o REAL grava o dia, avisa os profissionais e a regra de recebimento ainda nao muda (aviso aberto)")
    void connectingRealOpensTheNotice() {
        PaymentGatewayService g = gateway(REAL, false, null);

        g.setConnected(true, UUID.randomUUID());

        verify(settings).setText(eq(PaymentGatewayService.CONNECTED_AT), anyString(), any());
        verify(notifier).notifyProfessionals(any(OffsetDateTime.class));
    }

    @Test
    @DisplayName("dentro dos 7 dias: o aviso existe, connected() e false e o CPF ainda nao e exigido")
    void insideTheNotice() {
        PaymentGatewayService g = gateway(REAL, true, OffsetDateTime.now().minusDays(2).toString());

        assertThat(g.notice()).isPresent();
        assertThat(g.notice().get().changesAt()).isAfter(OffsetDateTime.now().plusDays(4));
        assertThat(g.connected()).isFalse();
        assertThat(g.cpfRequired()).isFalse();
    }

    @Test
    @DisplayName("passados os 7 dias: sem aviso, connected() e true e o CPF passa a ser exigido")
    void afterTheNotice() {
        PaymentGatewayService g = gateway(REAL, true, OffsetDateTime.now().minusDays(8).toString());

        assertThat(g.notice()).isEmpty();
        assertThat(g.connected()).isTrue();
        assertThat(g.cpfRequired()).isTrue();
    }

    @Test
    @DisplayName("sandbox liga na hora, sem aviso e sem exigir CPF (sem dinheiro real)")
    void sandboxIsImmediate() {
        PaymentGatewayService g = gateway(SANDBOX, false, null);
        g.setConnected(true, UUID.randomUUID());

        verify(notifier, never()).notifyProfessionals(any());
        PaymentGatewayService on = gateway(SANDBOX, true, null);
        assertThat(on.connected()).isTrue();
        assertThat(on.notice()).isEmpty();
        assertThat(on.cpfRequired()).isFalse();
    }

    @Test
    @DisplayName("desligar apaga o dia da conexao")
    void disconnectingClearsTheDay() {
        PaymentGatewayService g = gateway(REAL, true, OffsetDateTime.now().minusDays(1).toString());

        g.setConnected(false, UUID.randomUUID());

        verify(settings).setText(eq(PaymentGatewayService.CONNECTED_AT), eq(""), any());
        verify(notifier, never()).notifyProfessionals(any());
    }

    @Test
    @DisplayName("o portao do CPF (DEC-327): exige so depois do prazo da pessoa (leitura + 7 dias); com CPF passa; sem CPF 422")
    void cpfGate() {
        UserRepository users = mock(UserRepository.class);
        UUID withCpf = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        UUID unread = UUID.randomUUID();
        BaseUser a = new BaseUser();
        a.setId(withCpf);
        a.setCpf("52998224725");
        BaseUser f = new BaseUser();
        f.setId(fresh);
        BaseUser l = new BaseUser();
        l.setId(late);
        BaseUser u = new BaseUser();
        u.setId(unread);
        when(users.findById(withCpf)).thenReturn(Optional.of(a));
        when(users.findById(fresh)).thenReturn(Optional.of(f));
        when(users.findById(late)).thenReturn(Optional.of(l));
        when(users.findById(unread)).thenReturn(Optional.of(u));
        com.ospaulos.vupth.domain.terms.service.TermsReadingService terms =
                mock(com.ospaulos.vupth.domain.terms.service.TermsReadingService.class);
        when(terms.readAtOfRequired(org.mockito.ArgumentMatchers.anyCollection())).thenAnswer(inv -> {
            java.util.Map<UUID, OffsetDateTime> m = new java.util.HashMap<>();
            for (Object id : (java.util.Collection<?>) inv.getArgument(0)) {
                if (fresh.equals(id)) m.put(fresh, OffsetDateTime.now().minusDays(2));
                if (late.equals(id)) m.put(late, OffsetDateTime.now().minusDays(9));
                if (withCpf.equals(id)) m.put(withCpf, OffsetDateTime.now().minusDays(9));
            }
            return m;
        });
        var lock = new com.ospaulos.vupth.domain.payment.service.CpfLock(
                gateway(REAL, true, OffsetDateTime.now().minusDays(30).toString()), users,
                mock(com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository.class),
                mock(com.ospaulos.vupth.domain.owner.repository.OwnerRepository.class), terms);
        AccountCompleteGate gate = new AccountCompleteGate(lock, users);

        assertThatCode(() -> gate.assertComplete(fresh)).as("leu ha 2 dias: dentro do prazo, abre").doesNotThrowAnyException();
        assertThatCode(() -> gate.assertComplete(unread)).as("nao leu: sem prazo, sem trava").doesNotThrowAnyException();
        assertThatCode(() -> gate.assertComplete(withCpf)).doesNotThrowAnyException();
        assertThatThrownBy(() -> gate.assertComplete(late)).isInstanceOf(AccountIncompleteException.class);

        var off = new com.ospaulos.vupth.domain.payment.service.CpfLock(
                gateway(REAL, false, OffsetDateTime.now().minusDays(30).toString()), users,
                mock(com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository.class),
                mock(com.ospaulos.vupth.domain.owner.repository.OwnerRepository.class), terms);
        assertThatCode(() -> new AccountCompleteGate(off, users).assertComplete(late))
                .as("Asaas desligado: ninguem trava").doesNotThrowAnyException();
    }

    @Test
    @DisplayName("o Painel recebe changes_at (conexao REAL + 7 dias); sandbox, desligado ou sem dia: vazio")
    void changesAtForThePanel() {
        OffsetDateTime opened = OffsetDateTime.now().minusDays(2);
        assertThat(gateway(REAL, true, opened.toString()).changesAtIfConnected()).hasValueSatisfying(
                at -> assertThat(at).isEqualTo(opened.plusDays(7)));
        assertThat(gateway(REAL, false, opened.toString()).changesAtIfConnected()).isEmpty();
        assertThat(gateway(SANDBOX, true, opened.toString()).changesAtIfConnected()).isEmpty();
        assertThat(gateway(REAL, true, null).changesAtIfConnected()).isEmpty();
    }

    @Test
    @DisplayName("DEC-273: a trava do CPF comeca na meia-noite (fuso da loja) do dia em que o aviso acaba, antes da hora da virada")
    void cpfLockStartsAtMidnightOfDayX() {
        var zone = com.ospaulos.vupth.domain.shared.BusinessClock.zone();
        // a virada cai hoje, daqui a 1 minuto: o pagamento ainda nao virou, mas a trava ja vale desde a meia-noite
        OffsetDateTime opened = OffsetDateTime.now().plusMinutes(1).minusDays(PaymentGatewayService.NOTICE_DAYS);
        PaymentGatewayService g = gateway(REAL, true, opened.toString());

        var changes = opened.plusDays(PaymentGatewayService.NOTICE_DAYS);
        assertThat(g.cpfLockStartsAt()).isEqualTo(
                changes.atZoneSameInstant(zone).toLocalDate().atStartOfDay(zone).toOffsetDateTime());
        boolean sameDay = changes.atZoneSameInstant(zone).toLocalDate().equals(java.time.LocalDate.now(zone));
        assertThat(g.cpfRequired()).isEqualTo(sameDay);
        assertThat(g.connected()).isFalse();

        assertThat(gateway(SANDBOX, true, opened.toString()).cpfLockStartsAt()).isNull();
        assertThat(gateway(REAL, false, opened.toString()).cpfRequired()).isFalse();
    }

    @Test
    @DisplayName("DEC-523: o CPF do cliente e exigido na hora em que liga, tambem dentro dos 7 dias; desligado, nao")
    void clientCpfFromTheSwitch() {
        assertThat(gateway(REAL, true, OffsetDateTime.now().toString()).clientCpfRequired()).isTrue();
        assertThat(gateway(REAL, true, OffsetDateTime.now().minusDays(9).toString()).clientCpfRequired()).isTrue();
        assertThat(gateway(REAL, false, null).clientCpfRequired()).isFalse();
    }
}
