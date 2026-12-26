package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.payment.service.GatewayNoticeNotifier;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** virada-do-gateway (DEC-163): o aviso de 7 dias a todo profissional, por push e por e-mail. */
class GatewayNoticeNotifierTest {

    private final ProfessionalRepository professionals = mock(ProfessionalRepository.class);
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private final EmailSender email = mock(EmailSender.class);
    private final GatewayNoticeNotifier notifier = new GatewayNoticeNotifier(professionals, push, email);

    private static Professional professional(String mail, boolean active) {
        BaseUser user = new BaseUser();
        user.setId(UUID.randomUUID());
        user.setEmail(mail);
        if (!active) {
            user.deactivate();
        }
        Professional p = new Professional(user);
        p.setId(user.getId());
        return p;
    }

    @Test
    @DisplayName("push com o dia e o tipo, e-mail a quem tem; conta desativada nao recebe; a falha de um nao impede os outros")
    void tellsEveryActiveProfessional() {
        Professional broken = professional("quebra@vupth.test", true);
        Professional ok = professional("ok@vupth.test", true);
        Professional noMail = professional(null, true);
        Professional inactive = professional("fora@vupth.test", false);
        when(professionals.findAll()).thenReturn(List.of(broken, ok, noMail, inactive));
        doThrow(new IllegalStateException("push fora")).when(push).notifyUser(eq(broken.getId()), any(), any(), any());

        assertThat(notifier.notifyProfessionals(OffsetDateTime.parse("2026-12-30T12:00:00-03:00"))).isEqualTo(2);

        for (Professional p : List.of(ok, noMail)) {
            verify(push).notifyUser(eq(p.getId()), contains("30/12"), contains("CPF"),
                    argThat(d -> "GATEWAY_NOTICE".equals(d.get("type")) && d.get("changesAt") != null));
        }
        verify(push, never()).notifyUser(eq(inactive.getId()), any(), any(), any());
        verify(email).send(eq("ok@vupth.test"), contains("30/12"), anyString());
        verifyNoMoreInteractions(email);
    }
}
