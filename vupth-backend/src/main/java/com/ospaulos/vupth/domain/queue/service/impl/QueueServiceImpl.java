package com.ospaulos.vupth.domain.queue.service.impl;

import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInProgressResponse;
import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse;
import com.ospaulos.vupth.api.client.dto.response.ClientInQueueResponse;
import com.ospaulos.vupth.api.queue.dto.response.QueueResponse;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.queue.service.FinishingTimeline;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.queue.exception.ClientNotInQueueException;
import com.ospaulos.vupth.domain.queue.service.QueueService;
import com.ospaulos.vupth.domain.queue.service.ClientWaitCalculator;
import com.ospaulos.vupth.domain.queue.service.QueueUtils;
import com.ospaulos.vupth.domain.attendance.penalty.ExitPenaltyRule;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@AllArgsConstructor
@org.springframework.transaction.annotation.Transactional
public class QueueServiceImpl implements QueueService {

    // item #40: tolerancia (min) do gatilho de confirmacao da intencao. 0 = confirma exatamente quando
    // o atendimento previsto alcanca o horario-alvo. Aumentar antecipa a confirmacao (deixa de ceder antes).
    private static final int INTENT_CONFIRM_TOLERANCE_MINUTES = 0;

    private final AttendanceService attendanceService;

    private final ProfessionalRepository professionalRepository;
    private final AttendanceRepository attendanceRepository;
    private final com.ospaulos.vupth.domain.attendance.estimate.AttendanceEstimateRepository estimateRepository;
    private final ClientWaitCalculator clientWaitCalculator;
    private final com.ospaulos.vupth.domain.client.service.FirstAttendanceExemption firstAttendanceExemption;
    private final com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository penaltyEventRepository;

    @Override
    public QueueResponse getQueueOverview(Professional professional, Establishment establishment) {

        QueueResponse queueBase = getQueueForProfessional(professional, establishment);

        Optional<Attendance> currentAttendance = professional.getCurrentAttendance();

        if (currentAttendance.isEmpty()) {
            return queueBase;
        }

        AttendanceInProgressResponse attendanceInProgressResponse =
                attendanceService.buildAttendanceInProgressResponse(currentAttendance.orElse(null));

        // Obtenha os attendances futuros (queue)
        List<Attendance> queue = professional.getScheduledAttendances();

        // Get applicable intervals
        OffsetDateTime now = OffsetDateTime.now();

        int tempoRestanteAtendimentoAtual = attendanceInProgressResponse.remainingMinutes();
        int tempoRestanteFila = QueueUtils.calculateWaitingTimeForPosition(queue, now, queue.size(), professional);
        int totalRemaining = tempoRestanteAtendimentoAtual + tempoRestanteFila;

        int tempoEstimadoFila = tempoRestanteFila;
        int totalEstimated = currentAttendance.get().getOccupiedMinutes() + tempoEstimadoFila;

        int totalElapsed = attendanceInProgressResponse.elapsedMinutes()
                + (totalEstimated - totalRemaining);

        return new QueueResponse(
                queueBase.professionalId(),
                queueBase.professionalName(),
                queueBase.establishmentId(),
                queueBase.establishmentName(),
                queueBase.size(),
                queueBase.attendancesInQueue(),
                totalEstimated,
                totalElapsed,
                totalRemaining,
                //pausedTime,
                attendanceInProgressResponse
        );
    }

    @Override
    public ClientInQueueResponse enqueueAttendance(Attendance attendance, Professional professional) {

        List<Attendance> queue = professional.getScheduledAttendances();
        queue.add(attendance);

        return queueWaitingTime(attendance);
    }

    @Override
    public QueueResponse enqueueGuestAttendance(Attendance attendance, Professional professional) {
        // O attendance já foi persistido pelo attendanceService.createGuestAttendance().
        // Não é necessário manipular a lista em memória — getQueueOverview usa query ao banco.
        return getQueueOverview(professional, attendance.getEstablishment());
    }

    @Override
    public ClientInQueueResponse queueWaitingTime(Attendance attendance) {

        Professional professional = attendance.getProfessional();
        Establishment establishment = attendance.getEstablishment();

        QueueResponse fullQueue = getQueueOverview(professional, establishment);

        int clientPosition = findClientPosition(fullQueue, attendance.getId());

        if (clientPosition == -1) {
            throw new ClientNotInQueueException(attendance.getId());
        }

        // ETA ESTAVEL do cliente (item #37 lock). A projecao meal-aware segue valendo para o snapshot
        // da loja (cliente novo decidindo), nao para o ETA de quem ja esta na fila. A conta mora no
        // ClientWaitCalculator porque a multa de saida precisa exatamente deste numero.
        OffsetDateTime now = OffsetDateTime.now();
        int totalWaitingTime = clientWaitCalculator.clientWaitMinutes(attendance, now)
                .orElseThrow(() -> new ClientNotInQueueException(attendance.getId()));
        // S10 (26/09): a espera e o horario EXIBIDOS levam a folga de -10 min; a multa de saida abaixo e o
        // horario prometido (ingresso) seguem o tempo real — ninguem e punido pela folga.
        int displayedWait = QueueUtils.displayedWait(totalWaitingTime);
        OffsetDateTime startTime = now.plusMinutes(displayedWait);

        AttendanceInQueueResponse attendanceQueue = AttendanceInQueueResponse.fromEntity(attendance);

        UUID clientId = attendance.getClient() != null ? attendance.getClient().getId() : null;
        boolean penaltyExempt = firstAttendanceExemption.applies(clientId);

        return new ClientInQueueResponse(
                attendance.getId(),
                clientId,
                clientPosition + 1,
                attendanceQueue,
                fullQueue.size(),
                fullQueue.totalEstimatedMinutes(),
                fullQueue.totalRemainingMinutes(),
                displayedWait,
                startTime,
                attendance.getToleranceUntil(),
                // quem ja pagou a multa do 3o atraso sai sem nova multa (Andre, 26/09); e o cliente sem atendimento
                // finalizado tambem (DEC-104)
                penaltyExempt || penaltyEventRepository.existsByAttendanceIdAndType(attendance.getId(),
                        com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_ARRIVAL)
                        || attendance.isSuddenDropWindowOpen(now) // DEC-128: janela da queda brusca, sem multa de saida
                        ? new java.math.BigDecimal("0.00")
                        : ExitPenaltyRule.exitPenalty(now, attendance.getToleranceUntil(), totalWaitingTime),
                attendance.getClient() != null ? attendance.getClient().getLateCount() : 0,
                attendance.getClient() != null ? attendance.getClient().getLatesUntilPenalty()
                        : com.ospaulos.vupth.domain.client.service.LateArrivalService.LATES_PER_PENALTY,
                attendance.getPromisedTime(),
                penaltyExempt,
                attendance.isSuddenDropWindowOpen(now) ? attendance.getSuddenDropWindowUntil() : null,
                attendance.isSuddenDropWindowOpen(now) ? attendance.getSuddenDropFrom() : null
        );
    }

    private QueueResponse getQueueForProfessional(Professional professional, Establishment establishment) {

        // IMPORTANTE: não usar professional.getScheduledAttendances() aqui.
        // Esse método lê professional.attendances (coleção LAZY em memória) que pode estar
        // desatualizada — especialmente logo após um save() de um novo guest attendance.
        // A query direta ao banco garante dados consistentes.
        List<Attendance> scheduledQueue = attendanceRepository
                .findWaitingQueueByProfessionalAndEstablishment(
                        professional.getId(),
                        establishment.getId()
                );

        List<AttendanceInQueueResponse> itemInfos = new ArrayList<>();

        int totalEstimated = 0;
        int totalRemaining = 0;

        for (int i = 0; i < scheduledQueue.size(); i++) {
            Attendance attendance = scheduledQueue.get(i);

            AttendanceInQueueResponse attendanceInfo = attendanceService.buildAttendanceInQueueResponse(attendance);

            // item #38: encaixe contribui tempo rampado (i = clientes a frente agora); NORMAL = tempo cheio.
            int estimatedMinutes = QueueUtils.effectiveEstimatedMinutes(attendance, i);
            totalEstimated += estimatedMinutes;
            totalRemaining += estimatedMinutes;

            itemInfos.add(attendanceInfo);
        }

        return new QueueResponse(
                professional.getId(),
                professional.getName(),
                establishment.getId(),
                establishment.getName(),
                itemInfos.size(),
                itemInfos,
                totalEstimated,
                0,
                totalRemaining,
                null
        );
    }

    @Override
    // TODO: Move this code to ProfessionalService class
    public void updateQueueEstimates(Professional professional) {

        OffsetDateTime nextAvailableTime = calculateNextAvailableTime(professional);

        // Inclui LATE (item #19): o atrasado fica na fila e precisa ser renormalizado junto,
        // mantendo a posicao relativa (senao seu horario antigo o jogaria pro fim).
        List<Attendance> queuedAttendances = professional.getWaitingAttendances();

        updateQueueScheduledTimes(queuedAttendances, nextAvailableTime, QueueUtils.finishings(professional, nextAvailableTime));
    }

    @Override
    public void recalculateAfterQueueChange(java.util.UUID professionalId) {
        if (professionalId == null) {
            return;
        }
        professionalRepository.findByIdWithBaseUser(professionalId).ifPresent(this::updateQueueEstimates);
    }

    private OffsetDateTime calculateNextAvailableTime(Professional professional) {
        return professional.getCurrentAttendance()
                .map(currentAttendance -> {
                    int remainingTime = QueueUtils.busyMinutes(professional, OffsetDateTime.now());

                    log.info("Professional {} has is_active attendance - {} minutes remaining",
                            professional.getId(), remainingTime);

                    return OffsetDateTime.now().plusMinutes(remainingTime);
                })
                .orElseGet(() -> {
                    log.info("Professional {} available now", professional.getId());
                    return OffsetDateTime.now();
                });
    }

    /**
     * DEC-128 (limiares finais): a estimativa do cliente caiu de uma vez (quem estava a frente saiu, o corte acabou antes), medida pela
     * espera ANTERIOR: {@link Attendance#SUDDEN_DROP_LONG_MINUTES} min se ela era de 1 h ou mais, {@link Attendance#SUDDEN_DROP_SHORT_MINUTES}
     * se de menos. Espera anterior de 2h30 ou mais: nao avisa. Marca o momento, a estimativa antiga e liga o aviso; a janela de 20 min
     * sem multa so vale se a espera NOVA ficou abaixo de 1 h (a zona de multa). Ate {@link Attendance#SUDDEN_DROP_MAX} vezes por
     * atendimento e uma por janela de 20 min (sem cadeia de avisos). So conta o cliente com conta (convidado nao e multado).
     */
    static void registerSuddenDrop(Attendance attendance, OffsetDateTime oldTime, OffsetDateTime newTime, OffsetDateTime now) {
        if (oldTime == null || attendance.getClient() == null || attendance.getSuddenDropCount() >= Attendance.SUDDEN_DROP_MAX
                || attendance.isSuddenDropNoticeOpen(now)) {
            return;
        }
        long previousWait = Math.max(0, Duration.between(now, oldTime).toMinutes());
        long newWait = Math.max(0, Duration.between(now, newTime).toMinutes());
        long needed = previousWait >= Attendance.SUDDEN_DROP_ZONE_MINUTES
                ? Attendance.SUDDEN_DROP_LONG_MINUTES : Attendance.SUDDEN_DROP_SHORT_MINUTES;
        if (previousWait >= Attendance.SUDDEN_DROP_NO_NOTICE_FROM_MINUTES || Duration.between(newTime, oldTime).toMinutes() < needed) {
            return;
        }
        attendance.setSuddenDropInZone(newWait < Attendance.SUDDEN_DROP_ZONE_MINUTES);
        attendance.setSuddenDropAt(now);
        attendance.setSuddenDropFrom(oldTime);
        attendance.setSuddenDropCount(attendance.getSuddenDropCount() + 1);
        attendance.setSuddenDropNotified(false);
        attendance.recordSuddenDropResponse(null, null); // queda nova: a resposta e desta (guardar-dados-do-painel)
        log.info("[SuddenDrop] attendance={} estimativa caiu de {} para {} (queda {} de {})", attendance.getId(), oldTime, newTime,
                attendance.getSuddenDropCount(), Attendance.SUDDEN_DROP_MAX);
    }

    private void updateQueueScheduledTimes(List<Attendance> queuedAttendances, OffsetDateTime startTime,
                                           FinishingTimeline finishings) {

        if(queuedAttendances.isEmpty()){
            log.info("No queued attendances to update!");
            return;
        }

        // DEC-555: quem termina de agir e finalizado antes do proximo da fila
        OffsetDateTime currentTime = finishings.drain(startTime);

        for (Attendance attendance : queuedAttendances) {
            // item #40 (intencao de fila): uma intencao reserva um slot FIXO (scheduledTime = horario-alvo/encaixe)
            // e sorta ao fim da fila, cedendo a vez aos walk-ins. Como a lista vem ordenada por scheduledTime,
            // ao chegar aqui o currentTime ja acumulou todos os walk-ins A FRENTE — ou seja, e o horario PREVISTO
            // de atendimento desta intencao. Avaliamos a CONFIRMACAO (item #40, gatilho em evento de fila): se o
            // previsto encostou no alvo, a intencao deixa de ceder, vira SCHEDULED normal e trava no inicio da
            // fila (anchor) para nao ser cortada por futuros walk-ins. Enquanto nao confirma, mantem o slot e NAO
            // consome a timeline (currentTime nao avanca), senao empurraria os walk-ins de tras.
            if (attendance.isIntent()) {
                int etaToHere = (int) Math.max(0, Duration.between(startTime, currentTime).toMinutes());
                boolean confirm = QueueUtils.shouldConfirmIntent(
                        startTime, etaToHere, attendance.getTargetTime(), INTENT_CONFIRM_TOLERANCE_MINUTES);
                if (!confirm) {
                    log.debug("⏭️ Intent {} ainda cede (previsto={} < alvo={})",
                            attendance.getId(), currentTime, attendance.getTargetTime());
                    continue;
                }
                attendance.setIntent(false);
                attendance.setScheduledTime(startTime); // trava no inicio: futuros walk-ins (now > startTime) entram atras
                attendanceRepository.save(attendance);
                log.info("✅ Intent {} confirmada — previsto {} encostou no alvo {}",
                        attendance.getId(), currentTime, attendance.getTargetTime());
                continue;
            }

            // chao duro (15/09, PR #143): o agendado nunca comeca antes do horario marcado; quem vem atras conta dali
            if (attendance.getDesiredTime() != null && currentTime.isBefore(attendance.getDesiredTime())) {
                currentTime = finishings.drain(attendance.getDesiredTime());
            }

            OffsetDateTime oldTime = attendance.getScheduledTime();
            OffsetDateTime dropBefore = attendance.getSuddenDropAt();
            registerSuddenDrop(attendance, oldTime, currentTime, OffsetDateTime.now());

            attendance.setScheduledTime(currentTime);
            finishings.serve(attendance, currentTime);
            currentTime = finishings.drain(currentTime.plusMinutes(attendance.getOccupiedMinutes()));

            // queda-brusca-ao-ir-para-o-final: o recalculo roda em toda mutacao da fila; grava so quem mudou
            boolean moved = oldTime == null || !oldTime.isEqual(attendance.getScheduledTime());
            if (moved || dropBefore != attendance.getSuddenDropAt()) {
                attendanceRepository.save(attendance);
                if (moved && attendance.getId() != null) {
                    // guardar-dados-do-painel: o historico da previsao (o scheduled_time so guarda a ultima)
                    estimateRepository.save(new com.ospaulos.vupth.domain.attendance.estimate.AttendanceEstimate(
                            attendance.getId(), attendance.getScheduledTime(), OffsetDateTime.now()));
                }
                log.debug("⏰ Updated attendance {} - Old: {} → New: {}",
                        attendance.getId(), oldTime, attendance.getScheduledTime());
            }
        }

        log.info("Updated {} attendances in queue", queuedAttendances.size());
    }


        private int findClientPosition(QueueResponse queue, UUID attendanceId) {
        for (int i = 0; i < queue.size(); i++) {
            if (queue.attendancesInQueue().get(i).id().equals(attendanceId))
                return i;
        }
        return -1;
    }

}