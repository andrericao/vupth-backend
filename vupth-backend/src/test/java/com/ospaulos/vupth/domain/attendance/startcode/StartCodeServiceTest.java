package com.ospaulos.vupth.domain.attendance.startcode;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.service.CouponCreditService;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.referral.service.ReferralCreditService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** A conferencia do codigo (DEC-303): teto de tentativas, sem codigo e o Partner antigo. */
class StartCodeServiceTest {

    private final UUID id = UUID.randomUUID();
    private final Attendance attendance = new Attendance();
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private StartCodeService service;

    @BeforeEach
    void setUp() {
        AttendanceRepository repo = mock(AttendanceRepository.class);
        when(repo.findById(id)).thenReturn(Optional.of(attendance));
        service = new StartCodeService(repo, mock(QueueWebSocketPublisher.class), push);
    }

    @Test
    @DisplayName("sem codigo gerado (cliente sem app): inicia normal")
    void noCode() {
        assertThat(service.check(id, null, false, null)).isFalse();
    }

    @Test
    @DisplayName("na quinta tentativa errada, trava: so o iniciar sem codigo; com motivo, inicia sem codigo")
    void locksAfterFiveWrong() {
        attendance.setStartCode("123");
        for (int i = 1; i < StartCodeService.MAX_ATTEMPTS; i++) {
            assertThatThrownBy(() -> service.check(id, "999", false, null)).extracting("code").isEqualTo("START_CODE_INVALID");
        }
        assertThatThrownBy(() -> service.check(id, "999", false, null)).extracting("code").isEqualTo("START_CODE_LOCKED");
        assertThatThrownBy(() -> service.check(id, "123", false, null)).extracting("code").isEqualTo("START_CODE_LOCKED");
        assertThat(service.check(id, null, false, "sem bateria")).isTrue();
    }

    @Test
    @DisplayName("sem corpo: com a chave desligada, inicio normal; ligada, 422; com a escolha de iniciar sem codigo, vale sem motivo (DEC-441)")
    void legacyPartner() {
        attendance.setStartCode("123");
        assertThat(service.check(id, null, false, null)).isFalse();
        ReflectionTestUtils.setField(service, "required", true);
        assertThatThrownBy(() -> service.check(id, null, false, " ")).extracting("code").isEqualTo("START_CODE_REQUIRED");
        assertThat(service.check(id, null, true, null)).isTrue();
        service.markStartedWithoutCode(id, null);
        assertThat(attendance.isStartedWithoutCode()).isTrue();
        assertThat(attendance.getStartWithoutCodeReason()).isNull();
        assertThat(attendance.benefitsOnHold()).isTrue();
        service.markStartedWithoutCode(id, "  Cliente   sem bateria ");
        assertThat(attendance.getStartWithoutCodeReason()).isEqualTo("Cliente sem bateria");
    }

    @Test
    @DisplayName("DEC-439, celular descarregado: corte ja terminado, o cliente confirma depois e o cupom e a bonificacao valem; contesta, nao valem")
    void benefitsFollowTheAnswer() {
        CouponCreditService coupon = mock(CouponCreditService.class);
        ReferralCreditService referral = mock(ReferralCreditService.class);
        ReflectionTestUtils.setField(service, "couponCreditService", coupon);
        ReflectionTestUtils.setField(service, "referralCreditService", referral);
        UUID clientId = UUID.randomUUID();
        BaseUser user = new BaseUser();
        user.setId(clientId);
        attendance.setClient(new Client(user));
        attendance.setStatus(AttendanceStatus.FINISHED);
        service.markStartedWithoutCode(id, "Cliente sem bateria");
        verify(push).notifyUser(eq(clientId), anyString(), anyString(),
                eq(java.util.Map.of("type", "START_WITHOUT_CODE", "attendanceId", id.toString())));
        assertThat(attendance.benefitsOnHold()).isTrue();

        service.confirm(id, clientId, false);
        assertThat(attendance.benefitsOnHold()).isTrue();
        verifyNoInteractions(coupon, referral);
        assertThatThrownBy(() -> service.confirm(id, clientId, true)).extracting("code").isEqualTo("START_CONFIRMATION_NOT_PENDING");

        attendance.setStartClientConfirmed(null);
        service.confirm(id, clientId, true);
        assertThat(attendance.benefitsOnHold()).isFalse();
        verify(coupon).credit(id);
        verify(referral).credit(id);
    }
}
