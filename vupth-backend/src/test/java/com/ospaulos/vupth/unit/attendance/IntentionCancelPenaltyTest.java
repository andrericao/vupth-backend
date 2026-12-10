package com.ospaulos.vupth.unit.attendance;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.ExitPenaltyNotAcknowledgedException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRatingRepository;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.impl.AttendanceServiceImpl;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.domain.client.service.ClientPenaltyService;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.service.ClientWaitCalculator;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DEC-211 (multa-ao-cancelar-agendamento, CLI-30): cancelar o agendamento perto do horario cobra como sair da fila. */
@ExtendWith(MockitoExtension.class)
class IntentionCancelPenaltyTest {

    @Test
    @DisplayName("Resposta do agendamento: toleranceUntil do aceite e exitPenaltyValue de agora; isento vem 0.00")
    void responseExposesToleranceAndValue() {
        Attendance a = new Attendance();
        OffsetDateTime accepted = OffsetDateTime.now().minusMinutes(20);
        a.setCreatedAt(accepted);
        a.setScheduledTime(accepted.plusMinutes(45).plusSeconds(30));
        assertThat(com.ospaulos.vupth.domain.attendance.penalty.IntentionCancelPenalty.toleranceUntil(a))
                .isEqualTo(accepted.plusMinutes(10));
        assertThat(com.ospaulos.vupth.domain.attendance.penalty.IntentionCancelPenalty.amount(a, OffsetDateTime.now()))
                .isEqualByComparingTo("5.00");
        Attendance noSlot = new Attendance();
        assertThat(com.ospaulos.vupth.domain.attendance.penalty.IntentionCancelPenalty.toleranceUntil(noSlot)).isNull();
    }

    @Mock AttendanceRepository attendanceRepository;
    @Mock org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock ServiceItemRepository serviceItemRepository;
    @Mock ProfessionalRepository professionalRepository;
    @Mock ClientRepository clientRepository;
    @Mock EstablishmentRepository establishmentRepository;
    @Mock ClientPenaltyEventRepository penaltyEventRepository;
    @Mock AttendanceRatingRepository attendanceRatingRepository;
    @Mock ClientWaitCalculator clientWaitCalculator;
    @Mock ClientPenaltyService clientPenaltyService;
    @Mock com.ospaulos.vupth.domain.client.service.FirstAttendanceExemption firstAttendanceExemption;
    @Mock com.ospaulos.vupth.domain.testrun.service.TestRunService testRunService;
    @Mock com.ospaulos.vupth.domain.campaign.service.CouponService couponService;
    @Mock com.ospaulos.vupth.domain.client.service.ClientAbsenceService clientAbsenceService;
    @Mock com.ospaulos.vupth.domain.attendance.estimate.AttendanceEstimateRepository estimateRepository;
    @InjectMocks AttendanceServiceImpl attendanceService;

    private final UUID clientId = UUID.randomUUID();
    private final UUID attendanceId = UUID.randomUUID();
    private Attendance intention;

    @BeforeEach
    void setUp() {
        BaseUser user = new BaseUser();
        user.setId(clientId);
        intention = new Attendance();
        intention.setId(attendanceId);
        intention.setClient(new Client(user));
        intention.setStatus(AttendanceStatus.INTENTION);
        org.mockito.Mockito.lenient().when(attendanceRepository.findByIdEager(attendanceId)).thenReturn(Optional.of(intention));
    }

    private void slotIn(int minutes) {
        intention.setScheduledTime(OffsetDateTime.now().plusMinutes(minutes).plusSeconds(30));
    }

    @Test
    @DisplayName("1h ou mais do horario: cancela sem multa e sem pedir confirmacao")
    void farFromSlot_noPenalty() {
        slotIn(61);
        attendanceService.cancelIntention(attendanceId, clientId, null);
        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Menos de 1h sem confirmar: 409 com R$ 3,00 e o agendamento continua")
    void underOneHour_withoutAck_throwsWithAmount() {
        slotIn(45);
        assertThatThrownBy(() -> attendanceService.cancelIntention(attendanceId, clientId, null))
                .isInstanceOf(ExitPenaltyNotAcknowledgedException.class)
                .satisfies(e -> assertThat(((ExitPenaltyNotAcknowledgedException) e).getExitPenaltyValue())
                        .isEqualByComparingTo("3.00"));
        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.INTENTION);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("30 min ou menos, confirmado R$ 3,00: 409 com R$ 5,00 (confirmou menos)")
    void underThirty_ackTooLow_throws() {
        slotIn(20);
        assertThatThrownBy(() -> attendanceService.cancelIntention(attendanceId, clientId, new BigDecimal("3.00")))
                .isInstanceOf(ExitPenaltyNotAcknowledgedException.class)
                .satisfies(e -> assertThat(((ExitPenaltyNotAcknowledgedException) e).getExitPenaltyValue())
                        .isEqualByComparingTo("5.00"));
    }

    @Test
    @DisplayName("30 min ou menos, confirmado R$ 5,00: cancela e registra LATE_CANCEL de R$ 5,00")
    void underThirty_acked_registersPenalty() {
        slotIn(20);
        attendanceService.cancelIntention(attendanceId, clientId, new BigDecimal("5.00"));

        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        ArgumentCaptor<ClientPenaltyEvent> saved = ArgumentCaptor.forClass(ClientPenaltyEvent.class);
        verify(penaltyEventRepository).save(saved.capture());
        assertThat(saved.getValue().getType()).isEqualTo(PenaltyType.LATE_CANCEL);
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("5.00");
        assertThat(saved.getValue().getAttendanceId()).isEqualTo(attendanceId);
        assertThat(saved.getValue().getAcknowledgedAt()).isNotNull();
    }

    @Test
    @DisplayName("Sem estimativa congelada, vale o horario pedido")
    void usesDesiredTimeWithoutScheduled() {
        intention.setDesiredTime(OffsetDateTime.now().plusMinutes(50));
        assertThatThrownBy(() -> attendanceService.cancelIntention(attendanceId, clientId, null))
                .isInstanceOf(ExitPenaltyNotAcknowledgedException.class);
    }

    @Test
    @DisplayName("Sem horario nenhum: cancela sem multa")
    void noSlot_noPenalty() {
        attendanceService.cancelIntention(attendanceId, clientId, null);
        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Primeiro atendimento (DEC-104): cancela sem multa mesmo perto do horario")
    void firstAttendance_exempt() {
        slotIn(10);
        when(firstAttendanceExemption.applies(clientId)).thenReturn(true);
        attendanceService.cancelIntention(attendanceId, clientId, null);
        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("DEC-314: aceito faltando 20 min, cancelar 2 min depois esta na tolerancia de 5 min: sem multa")
    void withinTolerance_noPenalty() {
        intention.setCreatedAt(OffsetDateTime.now().minusMinutes(2));
        slotIn(18);
        attendanceService.cancelIntention(attendanceId, clientId, null);
        assertThat(intention.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("DEC-314: aceito faltando 20 min, cancelar 6 min depois passou da tolerancia: R$ 5,00")
    void afterShortTolerance_penalty() {
        intention.setCreatedAt(OffsetDateTime.now().minusMinutes(6));
        slotIn(14);
        assertThatThrownBy(() -> attendanceService.cancelIntention(attendanceId, clientId, null))
                .satisfies(e -> assertThat(((ExitPenaltyNotAcknowledgedException) e).getExitPenaltyValue())
                        .isEqualByComparingTo("5.00"));
    }

    @Test
    @DisplayName("DEC-314: aceito faltando 45 min, a tolerancia e de 10 min: aos 8 min ainda e de graca")
    void longTolerance_noPenalty() {
        intention.setCreatedAt(OffsetDateTime.now().minusMinutes(8));
        slotIn(37);
        attendanceService.cancelIntention(attendanceId, clientId, null);
        verify(penaltyEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Horario ja passou: conta como 0 min, R$ 5,00")
    void pastSlot_maxPenalty() {
        intention.setScheduledTime(OffsetDateTime.now().minusMinutes(5));
        assertThatThrownBy(() -> attendanceService.cancelIntention(attendanceId, clientId, null))
                .satisfies(e -> assertThat(((ExitPenaltyNotAcknowledgedException) e).getExitPenaltyValue())
                        .isEqualByComparingTo("5.00"));
    }
}
