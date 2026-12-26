package com.ospaulos.vupth.api.establishment.usecase;

import com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse;
import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse;
import com.ospaulos.vupth.api.establishment.dto.response.ProfessionalWithQueueResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Retorna o snapshot completo de um establishment:
 * - dados do establishment
 * - lista de profissionais vinculados
 * - para cada profissional: attendance em andamento + waiting queue (SCHEDULED)
 *
 * Endpoint: GET /establishment/id/{id}/professionals-with-queue
 * Access: public (GET /establishment/** is permitAll in SecurityConfig)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GetEstablishmentWithQueueUseCase {

    private final EstablishmentRepository establishmentRepository;
    private final ProfessionalRepository professionalRepository;
    private final AttendanceRepository attendanceRepository;

    // REQUIRES_NEW: o snapshot da fila roda numa transacao propria. Assim, quando este
    // use case e chamado em lote dentro da listagem (EstablishmentServiceImpl.minWaitMinutes),
    // uma falha em UM establishment faz rollback so da SUA transacao — sem marcar a transacao
    // da listagem como rollback-only (que estourava UnexpectedRollbackException e derrubava TODA
    // a lista com 500). Custo: 1 tx por establishment na listagem (ja era N+1; ver backlog perf).
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public EstablishmentWithProfessionalsResponse execute(UUID establishmentId) {

        log.info("GetEstablishmentWithQueueUseCase — establishmentId={}", establishmentId);

        Establishment establishment = establishmentRepository.findByIdEager(establishmentId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Establishment not found: " + establishmentId));

        // Item #31 (2a metade): profissional sem servico nao aparece para o cliente,
        // mesmo com a loja aberta. So entra na fila quem tem >= 1 servico.
        List<Professional> professionals = professionalRepository
                .findByEstablishmentIdWithServices(establishmentId).stream()
                .filter(prof -> prof.getServices() != null && !prof.getServices().isEmpty())
                // Decisao do Andre (19/09): a tela da loja mostra TODOS os profissionais, e o app os
                // separa em secoes pelo work_status que vai no snapshot ("Trabalhando: fulano e
                // sicrano · Fora: beltrano"). Por um dia a lista escondeu quem estava OFF ("entende-se
                // que esta em casa", 18/09); esconder criava um desencontro com a VITRINE, que conta
                // available_professionals sem olhar expediente — a lista anunciava 3 numa loja que
                // abria mostrando 0. Quem decide o que fazer com o status e a tela, nao a consulta.
                .toList();

        // SQL_SLOW da fila (09/11): duas consultas para a loja inteira, em vez de tres por profissional
        java.util.Map<UUID, Attendance> currentByProfessional = new java.util.HashMap<>();
        java.util.Map<UUID, Attendance> pausedByProfessional = new java.util.HashMap<>();
        java.util.Map<UUID, List<Attendance>> actingByProfessional = new java.util.HashMap<>();
        for (Attendance a : attendanceRepository.findCurrentByEstablishment(establishmentId)) {
            UUID pid = a.getProfessional().getId();
            if (a.getStatus() == AttendanceStatus.PROCESSING) { // deixar-agindo (DEC-539): nao ocupa o profissional
                actingByProfessional.computeIfAbsent(pid, k -> new java.util.ArrayList<>()).add(a);
                continue;
            }
            if (a.getStatus() == AttendanceStatus.PAUSED) {
                pausedByProfessional.put(pid, a);
            }
            Attendance seen = currentByProfessional.get(pid);
            // IN_PROGRESS vence PAUSED (Partner BUG7: o pausado so vale na falta do em curso)
            if (seen == null || (seen.getStatus() == AttendanceStatus.PAUSED && a.getStatus() == AttendanceStatus.IN_PROGRESS)) {
                currentByProfessional.put(pid, a);
            }
        }
        java.util.Map<UUID, List<Attendance>> waitingByProfessional = new java.util.HashMap<>();
        for (Attendance a : attendanceRepository.findWaitingQueueByEstablishment(establishmentId)) {
            waitingByProfessional.computeIfAbsent(a.getProfessional().getId(), k -> new java.util.ArrayList<>()).add(a);
        }

        List<ProfessionalWithQueueResponse> professionalDtos = professionals.stream()
                .map(prof -> ProfessionalWithQueueResponse.fromEntity(
                        prof,
                        currentByProfessional.get(prof.getId()),
                        waitingByProfessional.getOrDefault(prof.getId(), List.of()),
                        prof.getIntervals(), // ETA meal-aware (item #37 pre-req); inclui refeicoes
                        beside(pausedByProfessional.get(prof.getId()), actingByProfessional.get(prof.getId())),
                        OffsetDateTime.now())
                        .withProcessing(acting(actingByProfessional.get(prof.getId())),
                                besideCurrent(pausedByProfessional.get(prof.getId()), currentByProfessional.get(prof.getId()))))
                .toList();

        log.info("Establishment {} has {} professionals, total queue={}",
                establishmentId, professionals.size(),
                professionalDtos.stream().mapToInt(ProfessionalWithQueueResponse::queueCount).sum());

        return EstablishmentWithProfessionalsResponse.fromEntity(establishment, professionalDtos);
    }

    /** Os em aberto que pesam na previsao, alem do corrente: o pausado e os que estao agindo. */
    private static List<Attendance> beside(Attendance paused, List<Attendance> acting) {
        List<Attendance> all = new java.util.ArrayList<>(acting == null ? List.of() : acting);
        if (paused != null) {
            all.add(paused);
        }
        return all;
    }

    /** Quem termina de agir primeiro vem em cima. */
    private static List<AttendanceInQueueResponse> acting(List<Attendance> list) {
        return list == null ? List.of() : list.stream()
                .sorted(java.util.Comparator.comparing(Attendance::getProcessingEndsAt))
                .map(AttendanceInQueueResponse::fromEntity)
                .toList();
    }

    /** O pausado so aparece ao lado quando nao e ele mesmo o atual. */
    private static AttendanceInQueueResponse besideCurrent(Attendance paused, Attendance current) {
        return paused == null || paused == current ? null : AttendanceInQueueResponse.fromEntity(paused);
    }
}
