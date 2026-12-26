package com.ospaulos.vupth.domain.establishment.service.impl;

import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.service.AutoCloseService;
import com.ospaulos.vupth.domain.establishment.service.ClosingTimeMath;
import com.ospaulos.vupth.domain.establishment.service.EstablishmentOpenStatusService;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.model.ProfessionalShift;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalShiftRepository;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Implementacao do auto-fechamento (S1 fatia 5 / BUG1). Ver contrato em {@link AutoCloseService}.
 *
 * <p><b>Stateless por design:</b> nao ha "evento de fechamento" persistido — as fases derivam tudo
 * do estado atual ({@code work_status}, {@code closing_grace_until}, janela do estabelecimento).
 * O timer e so um palpite; a fonte da verdade e a re-consulta no disparo (mesmo principio dos
 * outros schedulers do projeto).</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoCloseServiceImpl implements AutoCloseService {

    private static final List<ProfessionalStatus> IN_SHIFT =
            List.of(ProfessionalStatus.WORKING, ProfessionalStatus.ON_BREAK);

    /** Atendimentos que mantem a drenagem viva (mesma lista das fatias 1/3). */
    private static final List<AttendanceStatus> ACTIVE_STATUSES = List.of(
            AttendanceStatus.SCHEDULED, AttendanceStatus.LATE,
            AttendanceStatus.IN_PROGRESS, AttendanceStatus.PAUSED, AttendanceStatus.PROCESSING);

    /** Fila de espera propria (quem recebe o anuncio de fila fechada). */
    private static final List<AttendanceStatus> WAITING_STATUSES = List.of(
            AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    private final ProfessionalRepository professionalRepository;
    private final AttendanceRepository attendanceRepository;
    private final EstablishmentOpenStatusService openStatusService;
    private final ProfessionalShiftRepository shiftRepository;

    /** Carencia entre o prompt e o auto-OFF. */
    @Value("${vupth.auto-close.grace-minutes:15}")
    private long graceMinutes = 15;

    /**
     * Regiao "logo apos o fechamento": quem CHEGA fora do horario a mais de este tanto do ultimo
     * {@code closing_time} chegou cedo para abrir e nao e incomodado. Nao vale para quem ja estava em
     * expediente naquele fechamento (loja-nao-dorme-aberta): esse fecha, passe o tempo que passar.
     */
    @Value("${vupth.auto-close.after-close-horizon-hours:6}")
    private long afterCloseHorizonHours = 6;

    @Override
    @Transactional
    public List<PromptedProfessional> promptDueClosings() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Duration horizon = Duration.ofHours(afterCloseHorizonHours);
        List<PromptedProfessional> prompted = new ArrayList<>();

        for (Professional professional : professionalRepository.findByWorkStatusIn(IN_SHIFT)) {
            Establishment establishment = professional.getEstablishment();
            if (!isPromptDue(professional, establishment, now, horizon)) {
                continue;
            }

            // O gatilho SEMPRE fecha a fila. Captura a fila viva para o anuncio QUEUE_CLOSING (eles
            // seguem sendo atendidos — drenagem); fila que ja estava fechada nao tem o que anunciar.
            boolean queueWasClosed = Boolean.FALSE.equals(professional.getAcceptingNew());
            List<WaitingClient> waiting = queueWasClosed ? List.of() : attendanceRepository
                    .findByProfessional_IdAndStatusInOrderByScheduledTimeAsc(
                            professional.getId(), WAITING_STATUSES)
                    .stream()
                    .filter(a -> a.getClient() != null)
                    .map(a -> new WaitingClient(a.getId(), a.getClient().getId()))
                    .toList();
            professional.setAcceptingNew(false);

            OffsetDateTime graceUntil = now.plusMinutes(graceMinutes);
            professional.setClosingGraceUntil(graceUntil);
            professionalRepository.save(professional);

            prompted.add(new PromptedProfessional(
                    professional.getId(), establishment.getId(), graceUntil, waiting));
            log.info("[AutoClose] prompt — professional={} estab={} graceUntil={} waiting={}",
                    professional.getId(), establishment.getId(), graceUntil, waiting.size());
        }
        return prompted;
    }

    @Override
    @Transactional
    public List<GraceOutcome> applyDueGraces() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        List<GraceOutcome> outcomes = new ArrayList<>();

        for (Professional professional : professionalRepository.findByClosingGraceUntilLessThanEqual(now)) {
            Establishment establishment = professional.getEstablishment();
            professional.setClosingGraceUntil(null); // so a drenagem arma outra

            boolean autoOff = false;
            if (professional.getWorkStatus().countsAsOpen() && establishment != null) {
                if (ClosingTimeMath.isWithin(scheduleOf(professional, establishment), now, establishment.zone())) {
                    // Expediente foi ESTENDIDO (closing_time mudou) — auto-correcao, nada a fechar.
                    log.info("[AutoClose] grace — professional={} de volta DENTRO do expediente; carencia limpa",
                            professional.getId());
                } else if (attendanceRepository.existsByProfessional_IdAndStatusIn(
                        professional.getId(), ACTIVE_STATUSES)) {
                    // Drenando: o finish do ultimo da o OFF (fatia 3). A fila tambem esvazia por cancelamento,
                    // saida ou falta, que nao dao OFF: outra carencia, sem novo aviso, confere de novo.
                    professional.setClosingGraceUntil(now.plusMinutes(graceMinutes));
                    log.info("[AutoClose] grace — professional={} drenando; confere de novo em {}min",
                            professional.getId(), graceMinutes);
                } else {
                    professional.setWorkStatus(ProfessionalStatus.OFF);
                    autoOff = true;
                    log.info("[AutoClose] grace VENCIDA — professional={} auto-OFF (sem sinalizacao em {}min)",
                            professional.getId(), graceMinutes);
                }
            }
            professionalRepository.save(professional);
            if (autoOff) {
                openStatusService.deriveFromProfessionals(establishment.getId());
            }
            outcomes.add(new GraceOutcome(
                    professional.getId(),
                    establishment != null ? establishment.getId() : null,
                    autoOff));
        }
        return outcomes;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OffsetDateTime> nextEventAt() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Duration horizon = Duration.ofHours(afterCloseHorizonHours);

        OffsetDateTime earliest = professionalRepository
                .findFirstByClosingGraceUntilIsNotNullOrderByClosingGraceUntilAsc()
                .map(Professional::getClosingGraceUntil)
                .orElse(null);

        for (Professional professional : professionalRepository.findByWorkStatusIn(IN_SHIFT)) {
            Establishment establishment = professional.getEstablishment();
            if (establishment == null) {
                continue;
            }
            // Prompt devido AGORA -> evento = ja. Quem ja foi avisado tem carencia armada e NAO conta como
            // "ja" — senao o timer ficaria em busy-loop reagendando para "agora".
            OffsetDateTime candidate = isPromptDue(professional, establishment, now, horizon)
                    ? now
                    : ClosingTimeMath.nextClosingInstant(scheduleOf(professional, establishment), now, establishment.zone());
            // Loja sem fechamento FUTURO (o de hoje ja passou e o resto da semana e 24h, fechado ou sem
            // horario): nao ha evento dela. Sem isto, o candidato nulo derrubava o laco de TODAS as lojas —
            // e com ele a troca de status de qualquer profissional (500 NPE no app, 26/09).
            if (candidate == null) {
                continue;
            }
            if (earliest == null || candidate.isBefore(earliest)) {
                earliest = candidate;
            }
        }
        return Optional.ofNullable(earliest).filter(Objects::nonNull);
    }

    /**
     * O profissional deve receber o prompt "quer fechar?" AGORA? Em expediente, fora do horario dele e
     * <b>sem carencia armada</b>, numa de duas situacoes:
     * <ul>
     *   <li>logo apos o fechamento (ate {@code horizon});</li>
     *   <li>em qualquer hora, se ja estava em expediente naquele fechamento — o servidor parado na hora de
     *       fechar nao perde mais o fechamento do dia.</li>
     * </ul>
     *
     * <p>loja-nao-dorme-aberta (DEC-474): a fila fechada ({@code accepting_new=false}) NAO isenta. O profissional
     * nasce com ela fechada e "Trabalhando" nao a abre, entao quem nunca a abriu (ou so usa agenda) dormia aberto.</p>
     */
    private boolean isPromptDue(Professional professional, Establishment establishment,
                               OffsetDateTime now, Duration horizon) {
        if (establishment == null || professional.getClosingGraceUntil() != null) {
            return false;
        }
        Function<LocalDate, DayHours> schedule = scheduleOf(professional, establishment);
        if (ClosingTimeMath.isWithin(schedule, now, establishment.zone())) {
            return false;
        }
        OffsetDateTime lastClosing = ClosingTimeMath.mostRecentClosingInstant(schedule, now, establishment.zone());
        if (lastClosing == null) {
            return false; // sem hora de fechar na ultima semana: regra em aberto com o Andre (DEC-474)
        }
        return Duration.between(lastClosing, now).compareTo(horizon) <= 0
                || wasInShiftAt(professional, lastClosing);
    }

    /**
     * O horario de cada data para o fechamento (DEC-474): o que o PROFISSIONAL determinou para o dia (a data vale
     * sobre a semana). Dia em que ele nao tem hora de fechar (sem agenda, fechado ou 24h) segue o da loja.
     */
    private static Function<LocalDate, DayHours> scheduleOf(Professional professional, Establishment establishment) {
        BusinessHours own = professional.getWorkingHours();
        BusinessHours store = establishment.getBusinessHours();
        return date -> {
            DayHours day = own.on(date);
            return ClosingTimeMath.hasClosing(day) ? day : store.on(date);
        };
    }

    /** Sem turno aberto registrado, conta como quem ja estava: na duvida, a loja nao dorme aberta. */
    private boolean wasInShiftAt(Professional professional, OffsetDateTime instant) {
        return shiftRepository.findByProfessionalIdAndEndedAtIsNull(professional.getId()).stream()
                .map(ProfessionalShift::getStartedAt)
                .allMatch(startedAt -> startedAt.isBefore(instant));
    }
}
