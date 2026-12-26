package com.ospaulos.vupth.domain.attendance.processing;

import com.ospaulos.vupth.api.queue.dto.response.QueueResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceInvalidStatusException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.feature.AppFeatureService;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.service.QueueService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * deixar-agindo (DEC-539 a 541): aplica, deixa agir, revisa quantas vezes quiser e finaliza. Quem esta agindo nao ocupa o
 * profissional. O relogio e so lembrete: chegar a zero nao muda nada aqui. A trava na linha do profissional faz a revisao e o inicio
 * de outro atendimento acontecerem um depois do outro: nunca ficam dois em atendimento.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessingService {

    static final int MAX_MINUTES = 24 * 60;

    private final AttendanceRepository attendances;
    private final ProfessionalRepository professionals;
    private final AppFeatureService features;
    private final QueueService queueService;

    /** Em atendimento → deixando agir. Sem {@code minutes}, o tempo agindo do servico. */
    @Transactional
    public QueueResponse process(UUID professionalId, UUID attendanceId, Integer minutes) {
        if (!features.isEnabled(AppFeatureService.PROCESSING, professionalId)) {
            throw ProcessingException.disabled();
        }
        Professional professional = lock(professionalId);
        Attendance attendance = owned(professionalId, attendanceId);
        if (attendance.getStatus() != AttendanceStatus.IN_PROGRESS) {
            throw new AttendanceInvalidStatusException(attendance.getStatus(), AttendanceStatus.IN_PROGRESS);
        }
        if (attendance.getApplicationMinutes() == null) {
            throw ProcessingException.serviceWithoutProcessing();
        }
        int acting = minutes != null ? minutes : attendance.getActingMinutes();
        if (acting < 1 || acting > MAX_MINUTES) {
            throw ProcessingException.invalidMinutes();
        }
        attendance.startProcessing(OffsetDateTime.now(), acting);
        attendances.save(attendance);
        ReviewCycle.release(attendances, attendanceId);
        log.info("[Processing] attendance={} deixando agir por {} min", attendanceId, acting);
        return overview(professional, attendance);
    }

    /** DEC-548: muda quanto falta para terminar de agir, contado de agora. So o relogio muda; segue agindo. */
    @Transactional
    public QueueResponse changeTime(UUID professionalId, UUID attendanceId, Integer minutes) {
        Professional professional = lock(professionalId);
        Attendance attendance = owned(professionalId, attendanceId);
        if (attendance.getStatus() != AttendanceStatus.PROCESSING) {
            throw new AttendanceInvalidStatusException(attendance.getStatus(), AttendanceStatus.PROCESSING);
        }
        if (minutes == null || minutes < 1 || minutes > MAX_MINUTES) {
            throw ProcessingException.invalidMinutes();
        }
        attendance.changeProcessingEnd(OffsetDateTime.now().plusMinutes(minutes));
        attendances.save(attendance);
        log.info("[Processing] attendance={} age por mais {} min", attendanceId, minutes);
        return overview(professional, attendance); // a finalizacao mudou de hora: a previsao dos proximos tambem
    }

    /** Deixando agir → em atendimento. Quem estava em atendimento para e volta sozinho quando a revisao acaba. */
    @Transactional
    public QueueResponse review(UUID professionalId, UUID attendanceId) {
        Professional professional = lock(professionalId);
        Attendance attendance = owned(professionalId, attendanceId);
        if (attendance.getStatus() != AttendanceStatus.PROCESSING) {
            throw new AttendanceInvalidStatusException(attendance.getStatus(), AttendanceStatus.PROCESSING);
        }
        ReviewCycle.assertNoReview(professional);
        pauseCurrentFor(professional, attendanceId);
        attendance.startReview(OffsetDateTime.now());
        attendances.save(attendance);
        log.info("[Processing] attendance={} em revisao numero {}", attendanceId, attendance.getReviewCount());
        return overview(professional, attendance);
    }

    /** Deixando agir ou em revisao → finalizando (DEC-555). O paralelo para e volta sozinho, como na revisao. */
    @Transactional
    public QueueResponse startFinishing(UUID professionalId, UUID attendanceId) {
        Professional professional = lock(professionalId);
        Attendance attendance = owned(professionalId, attendanceId);
        boolean acting = attendance.getStatus() == AttendanceStatus.PROCESSING;
        if (!acting && (!attendance.isInReview() || attendance.getFinishingStartedAt() != null)) {
            throw new AttendanceInvalidStatusException(attendance.getStatus(), AttendanceStatus.PROCESSING);
        }
        if (acting) {
            ReviewCycle.assertNoReview(professional);
            pauseCurrentFor(professional, attendanceId);
        }
        attendance.startFinishing(OffsetDateTime.now());
        attendances.save(attendance);
        log.info("[Processing] attendance={} em finalizacao", attendanceId);
        return overview(professional, attendance);
    }

    private void pauseCurrentFor(Professional professional, UUID attendanceId) {
        professional.getCurrentAttendance().filter(a -> a.getStatus() == AttendanceStatus.IN_PROGRESS).ifPresent(other -> {
            other.pauseTimer();
            other.setPausedByReviewOf(attendanceId);
            attendances.save(other);
        });
    }

    private QueueResponse overview(Professional professional, Attendance attendance) {
        queueService.updateQueueEstimates(professional);
        return queueService.getQueueOverview(professional, attendance.getEstablishment());
    }

    /** A trava vem antes de ler o atendimento, para a checagem valer sobre o estado de agora. */
    private Professional lock(UUID professionalId) {
        professionals.lockById(professionalId);
        return professionals.findByIdWithBaseUser(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));
    }

    /** O de outro profissional responde como um que nao existe. */
    private Attendance owned(UUID professionalId, UUID attendanceId) {
        return attendances.findByIdEager(attendanceId)
                .filter(a -> a.getProfessional() != null && professionalId.equals(a.getProfessional().getId()))
                .orElseThrow(() -> new AttendanceNotFoundException(attendanceId));
    }
}
