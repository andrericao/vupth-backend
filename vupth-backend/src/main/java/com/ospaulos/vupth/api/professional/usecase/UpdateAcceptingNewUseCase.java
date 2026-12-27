package com.ospaulos.vupth.api.professional.usecase;

import com.ospaulos.vupth.api.professional.dto.response.ProfessionalQuickCreateResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * S1 (fatia 3) — "fechar fila" ({@code accepting_new}). O profissional para de aceitar CLIENTES
 * NOVOS na fila viva, mas quem ja esta segue sendo atendido (padrao drenagem).
 *
 * <p>Regras (decisao Andre 2026-07-22):</p>
 * <ul>
 *   <li><b>Gate:</b> cliente novo entrando na FILA VIVA ({@code POST /attendances}, walk-in
 *       imediato OU intent #40 com {@code targetTime} — ambos nascem SCHEDULED na fila) e barrado —
 *       {@code 409 PROFESSIONAL_NOT_ACCEPTING_NEW}. Agendar data futura segue livre via INTENTION
 *       (#4, {@code POST /attendances/intentions}, fora da fila); guest e aceite de corte (acoes do
 *       proprio profissional) tampouco passam pelo gate.</li>
 *   <li><b>Anuncio:</b> ao fechar com fila viva, cada cliente na fila e avisado (WS
 *       {@code QUEUE_CLOSING} + push, pos-commit no controller) — ele AINDA sera atendido.</li>
 *   <li><b>Nao tira da loja (DEC-586, substitui a DEC-37):</b> fechar a fila, mesmo vazia, nao muda o {@code work_status}: ele segue
 *       na loja e ela aberta. Sai quando toca em Fora ou no fechamento automatico.</li>
 *   <li><b>Reabertura:</b> {@code value=true} manual, ou automatica ao voltar de {@code OFF} para
 *       expediente (turno novo — ver {@link UpdateProfessionalStatusUseCase}).</li>
 * </ul>
 *
 * <p>HTTP: {@code PATCH /professional/me/accepting-new}, Auth: ROLE_PROFESSIONAL. Idempotente.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UpdateAcceptingNewUseCase {

    /** Fila de espera propria (quem recebe o anuncio de fila fechada). */
    private static final List<AttendanceStatus> WAITING_STATUSES = List.of(
            AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    private final ProfessionalRepository professionalRepository;
    private final AttendanceRepository attendanceRepository;
    private final com.ospaulos.vupth.domain.attendance.cut.service.CutRequestService cutRequestService;

    /** Cliente na fila no momento do fechamento (capturado na transacao, p/ o anuncio pos-commit). */
    public record WaitingClient(UUID attendanceId, UUID clientId) {}

    /**
     * @param response      read-back do profissional (mesmo DTO do {@code /me})
     * @param waitingClients clientes registrados na fila no momento do fechamento (vazio ao reabrir)
     */
    public record Result(ProfessionalQuickCreateResponse response,
                         List<WaitingClient> waitingClients) {}

    @Transactional
    public Result execute(UUID userId, boolean value) {
        log.info("[AcceptingNew] execute — user={} value={}", userId, value);

        Professional professional = professionalRepository
                .findByIdWithBaseUserAndEstablishment(userId)
                .orElseThrow(() -> new ProfessionalNotFoundException(userId));

        professional.setAcceptingNew(value);
        boolean withQueue = professional.getOperationMode() != com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY;
        if (withQueue) { // DEC-585: fila e agenda tem um toggle so; fechou a fila, a agenda de hoje tambem fecha para clientes novos
            professional.setAgendaClosedOn(value ? null
                    : com.ospaulos.vupth.domain.shared.BusinessClock.today(professional.zone()));
        }
        professionalRepository.save(professional);

        if (withQueue && value) {
            cutRequestService.expireRequestsForOpenedDays(userId); // quem solicitou agora agenda direto
        }

        List<WaitingClient> waitingClients = List.of();

        if (!value) {
            // Anuncio: quem ja esta na fila segue sendo atendido — captura (attendance, client)
            // dentro da transacao (client e lazy). Convidado (client null) nao recebe.
            waitingClients = attendanceRepository
                    .findByProfessional_IdAndStatusInOrderByScheduledTimeAsc(userId, WAITING_STATUSES)
                    .stream()
                    .filter(a -> a.getClient() != null)
                    .map(a -> new WaitingClient(a.getId(), a.getClient().getId()))
                    .toList();
        }

        log.info("[AcceptingNew] updated — id={} acceptingNew={} waiting={}",
                userId, value, waitingClients.size());

        return new Result(
                new ProfessionalQuickCreateResponse(
                        professional.getId(),
                        professional.getBaseUser().getFirstName(),
                        professional.getSpecialty(),
                        professional.getBaseUser().getNickname(),
                        professional.getEstablishment() != null ? professional.getEstablishment().getId() : null,
                        professional.getEstablishment() != null ? professional.getEstablishment().getName() : null,
                        professional.getIsAvailable(),
                        professional.getWorkStatus(),
                        professional.getAcceptingNew(),
                        professional.getOperationMode(),
                        null
                ),
                waitingClients
        );
    }
}
