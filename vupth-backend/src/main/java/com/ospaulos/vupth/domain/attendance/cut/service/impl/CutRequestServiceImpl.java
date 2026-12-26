package com.ospaulos.vupth.domain.attendance.cut.service.impl;

import com.ospaulos.vupth.api.attendance.dto.request.CutRequestRequest;
import com.ospaulos.vupth.api.attendance.dto.response.CutRequestResponse;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.model.CutRequest;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.cut.service.CutRequestService;
import com.ospaulos.vupth.domain.attendance.exception.CutRequestExpiredException;
import com.ospaulos.vupth.domain.attendance.exception.CutRequestNotPendingException;
import com.ospaulos.vupth.domain.attendance.exception.ServiceItemNotOfProfessionalException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.client.exception.ClientNotFoundException;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAffiliatedException;
import com.ospaulos.vupth.domain.queue.service.HandsOn;
import com.ospaulos.vupth.domain.queue.service.QueueUtils;
import com.ospaulos.vupth.domain.queue.service.QueueUtils.AgendaSlot;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.shared.BusinessClock;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class CutRequestServiceImpl implements CutRequestService {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.payment.service.CpfLock cpfLock;


    /** Validade do pedido: expira em 5min sem resposta (auto-nega — fatia 3). */
    static final long VALIDITY_MINUTES = 5;

    private final CutRequestRepository cutRequestRepository;
    private final ProfessionalRepository professionalRepository;
    private final EstablishmentRepository establishmentRepository;
    private final ClientRepository clientRepository;
    private final ServiceItemRepository serviceItemRepository;
    private final AttendanceService attendanceService;
    private final QueueWebSocketPublisher queuePublisher;
    private final PushNotificationPublisher pushPublisher;

    /** O cupom do pedido (cupom-no-pedido-de-corte): conferido ao pedir e aplicado ao aceitar. Opcional (testes de unidade). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.campaign.service.CouponService couponService;

    /** Relogio do servico. Os testes de borda do vencimento (pedido-vence-no-horario) trocam por um fixo. */
    private Clock clock = Clock.systemDefaultZone();

    void setClock(Clock clock) {
        this.clock = clock;
    }

    @Override
    public CutRequestResponse createCutRequest(CutRequestRequest request, UUID clientId) {
        log.info("[CutRequest] create — client={} professional={} establishment={}",
                clientId, request.professionalId(), request.establishmentId());
        com.ospaulos.vupth.domain.attendance.exception.SelfBookingException.rejectIfSame(clientId, request.professionalId());

        Establishment establishment = establishmentRepository.findById(request.establishmentId())
                .orElseThrow(() -> new EstablishmentNotFoundException(request.establishmentId()));
        // desativar-conta: loja desativada ou removida nao recebe pedido de corte.
        if (!establishment.acceptsClients()) {
            throw new com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException(establishment.getId());
        }
        Professional professional = professionalRepository.findById(request.professionalId())
                .orElseThrow(() -> new ProfessionalNotFoundException(request.professionalId()));
        if (cpfLock != null) { // DEC-273: dono ou profissional sem CPF depois do prazo do Asaas
            cpfLock.assertStoreAcceptsClients(establishment);
            cpfLock.assertProfessionalAcceptsClients(professional);
        }
        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> new ClientNotFoundException(clientId));

        // Profissional tem de ser afiliado a loja do pedido.
        if (professional.getEstablishment() == null
                || !professional.getEstablishment().getId().equals(establishment.getId())) {
            throw new ProfessionalNotAffiliatedException(professional.getId());
        }

        // DEC-484 (altera a D9 de 25/09): so agenda recebe solicitacao com dia e hora; sem horario seria entrada na fila.
        if (request.desiredTime() == null && professional.getOperationMode() == com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY) {
            throw new com.ospaulos.vupth.domain.professional.exception.ProfessionalAgendaOnlyException(professional.getId());
        }
        // DEC-27 (Andre, 05/10): o cliente SEMPRE pode pedir — loja aberta ou fechada, profissional em Fora,
        // fila fechada — e quem decide e o profissional. Saiu o 409 CUT_REQUEST_NOT_ALLOWED da loja aberta.

        List<ServiceItem> serviceItems = serviceItemRepository.findAllById(request.serviceItemIds());
        if (serviceItems.isEmpty()) {
            throw new ServiceItemNotFoundException();
        }
        ServiceItemNotFoundException.rejectRemoved(serviceItems);
        // Invariante servico<->profissional (mesma do createAttendance — BUG8): todo item e do prof.
        for (ServiceItem item : serviceItems) {
            if (item.getProfessional() == null || !professional.getId().equals(item.getProfessional().getId())) {
                throw new ServiceItemNotOfProfessionalException(item.getId(), professional.getId());
            }
        }

        // cupom-no-pedido-de-corte: o cupom que o cliente escolheu tem de valer agora (senao 422/409 e ele sabe na hora)
        if (request.couponCampaignId() != null && couponService != null) {
            couponService.assertUsable(clientId, request.couponCampaignId());
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        // DEC-460 e DEC-461: com horario, so se solicita em dia nao liberado e fora da folga
        rejectIfDayNotRequestable(professional, request.desiredTime());
        // solicitar-agendamento: o dia pedido nao esta liberado na agenda do profissional (fechado para ele ou para a loja)
        boolean agendaRequested = isAgendaClosedOn(professional, request.desiredTime());
        if (request.desiredTime() != null) {
            professionalRepository.lockById(professional.getId()); // a conferencia do horario e a gravacao viram uma coisa so
        }
        // DEC-302: o pedido segura o horario; cruzamento de ate 10 min ajusta o de quem pediu depois, acima disso 409
        OffsetDateTime desiredTime = agendaRequested && request.desiredTime() != null
                ? fitAmongRequests(professional.getId(), request.desiredTime(), HandsOn.of(serviceItems))
                : request.desiredTime();
        // DEC-515: horario que ja tem dono nao vira pedido (409 AGENDA_SLOT_TAKEN); cruzou ate 10 min, o pedido anda para depois
        if (desiredTime != null) {
            desiredTime = fitInAgenda(professional, establishment, request.desiredTime(), desiredTime, serviceItems);
        }
        boolean firstAgendaRequest = agendaRequested && cutRequestRepository
                .findByProfessionalIdAndStatusAndAgendaRequestedTrue(professional.getId(), CutRequestStatus.PENDING).isEmpty();
        CutRequest cut = new CutRequest();
        cut.setAgendaRequested(agendaRequested);
        cut.setCouponCampaignId(request.couponCampaignId());
        cut.setClient(client);
        cut.setProfessional(professional);
        cut.setEstablishment(establishment);
        cut.setServiceItems(serviceItems);
        cut.setStatus(CutRequestStatus.PENDING);
        cut.setCreatedAt(now);
        cut.setExpiresAt(expiresAtFor(desiredTime, now, professional.getWorkStatus(), establishment.zone()));
        cut.setDesiredTime(desiredTime);
        cut.setRequestedTime(request.desiredTime());
        CutRequest saved = cutRequestRepository.save(cut);

        notifyProfessional(saved);
        // fechou o dia de proposito (DEC-583/585): nao pedir que ele libere a agenda
        if (firstAgendaRequest && !professional.hasClosedAgendaOn(BusinessClock.dateAt(desiredTime, professional.zone()))) {
            notifyAgendaRelease(saved);
        }

        log.info("[CutRequest] create — id={} PENDING expiresAt={}", saved.getId(), saved.getExpiresAt());
        return CutRequestResponse.fromEntity(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CutRequestResponse> listPendingForProfessional(UUID professionalId) {
        List<CutRequest> pending = cutRequestRepository
                .findByProfessionalIdAndStatusOrderByCreatedAtAsc(professionalId, CutRequestStatus.PENDING);
        log.info("[CutRequest] list pending — professional={} count={}", professionalId, pending.size());
        return pending.stream().map(CutRequestResponse::fromEntity).toList();
    }

    @Override
    // noRollbackFor: o aceite defensivo persiste o EXPIRED (auto-nega) mesmo lancando 409 —
    // sem isso o rollback padrao da RuntimeException desfaz o flip e o pedido volta a PENDING.
    @Transactional(noRollbackFor = CutRequestExpiredException.class)
    public CutRequestResponse acceptCutRequest(UUID cutRequestId, UUID professionalId) {
        return acceptCutRequest(cutRequestId, professionalId, true);
    }

    @Override
    @Transactional(noRollbackFor = CutRequestExpiredException.class)
    public CutRequestResponse acceptCutRequest(UUID cutRequestId, UUID professionalId, boolean expireOpenedDays) {
        log.info("[CutRequest] accept — id={} professional={}", cutRequestId, professionalId);
        professionalRepository.lockById(professionalId); // mesma ordem de quem agenda: profissional, depois o pedido
        CutRequest cut = loadOwnedPending(cutRequestId, professionalId);
        requireStillPending(cutRequestId);

        OffsetDateTime now = OffsetDateTime.now(clock);
        if (isExpired(cut, now)) {
            // Defensivo: mesmo antes do timer rodar, um aceite fora da janela auto-nega — e avisa como
            // o timer avisaria (pedido-vence-no-horario: aceitar as 14:30 um pedido das 14:00 nao vale).
            cut.setStatus(CutRequestStatus.EXPIRED);
            cut.setRespondedAt(now);
            cutRequestRepository.save(cut);
            notifyExpired(cut);
            throw new CutRequestExpiredException(cutRequestId);
        }

        // Pedido para outro dia (aceite-vira-agendamento): vira agendamento (INTENTION) naquele dia e
        // horario. Para hoje ou sem dia: aceite explicito = autorizacao, nasce um SCHEDULED na cauda
        // (bypassa o gate C1).
        boolean otherDay = becomesAppointment(cut.getProfessional(), cut.getDesiredTime(), now, cut.getEstablishment().zone());
        if (otherDay && cut.isAgendaRequested()) {
            openAgendaDay(cut); // solicitar-agendamento: aceitar o pedido libera a agenda daquele dia
        }
        Attendance attendance = otherDay
                ? attendanceService.createIntentionFromCutRequest(cut.getProfessional(), cut.getEstablishment(),
                        cut.getClient(), cut.getServiceItems(), cut.getDesiredTime())
                : attendanceService.createScheduledFromCutRequest(
                        cut.getProfessional(), cut.getEstablishment(), cut.getClient(), cut.getServiceItems());

        boolean couponApplied = applyCoupon(cut, attendance);
        cut.setStatus(CutRequestStatus.ACCEPTED);
        cut.setRespondedAt(now);
        cut.setResultingAttendance(attendance);
        CutRequest saved = cutRequestRepository.save(cut);

        String noCoupon = cut.getCouponCampaignId() != null && !couponApplied
                ? " O cupom não pode ser aplicado: o atendimento sai no preço cheio." : "";
        String accepted = (otherDay
                ? "Seu pedido de atendimento foi aceito — você está agendado para " + formatDay(cut.getDesiredTime(), cut.getEstablishment().zone()) + "."
                : "Seu pedido de atendimento foi aceito — você entrou na fila.") + noCoupon;
        if (!otherDay) {
            queuePublisher.broadcastQueue(cut.getEstablishment().getId());
        }
        queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                "CUT_ACCEPTED", attendance.getId(), cut.getEstablishment().getId(), accepted)
                .withCutRequestId(cut.getId()));
        pushPublisher.notifyUser(cut.getClient().getId(), "Pedido de atendimento aceito",
                (otherDay ? "Você está agendado para " + formatDay(cut.getDesiredTime(), cut.getEstablishment().zone()) + "."
                        : "Você entrou na fila.") + noCoupon,
                Map.of("type", "CUT_ACCEPTED",
                        "attendanceId", String.valueOf(attendance.getId()),
                        "attendanceStatus", String.valueOf(attendance.getStatus()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));

        if (otherDay && cut.isAgendaRequested() && expireOpenedDays) {
            expireRequestsForOpenedDays(professionalId); // os outros pedidos desse dia agora agendam direto
        }

        log.info("[CutRequest] accept — id={} ACCEPTED -> attendance={}", cutRequestId, attendance.getId());
        return CutRequestResponse.fromEntity(saved);
    }

    @Override
    public CutRequestResponse refuseCutRequest(UUID cutRequestId, UUID professionalId) {
        log.info("[CutRequest] refuse — id={} professional={}", cutRequestId, professionalId);
        CutRequest cut = loadOwnedPending(cutRequestId, professionalId);
        requireStillPending(cutRequestId);

        cut.setStatus(CutRequestStatus.REFUSED);
        cut.setRespondedAt(OffsetDateTime.now(clock));
        CutRequest saved = cutRequestRepository.save(cut);

        queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                "CUT_REFUSED", null, cut.getEstablishment().getId(),
                "Seu pedido de atendimento foi recusado.").withCutRequestId(cut.getId()));
        pushPublisher.notifyUser(cut.getClient().getId(), "Pedido de atendimento recusado",
                "O profissional não pode te atender agora.",
                Map.of("type", "CUT_REFUSED",
                        "cutRequestId", String.valueOf(cutRequestId),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));

        log.info("[CutRequest] refuse — id={} REFUSED", cutRequestId);
        return CutRequestResponse.fromEntity(saved);
    }

    /** O motivo que vai no aviso do pedido encerrado porque o horario foi ocupado (DEC-515). */
    static final String SLOT_TAKEN = "SLOT_TAKEN";

    /** O horario do pedido entre os ja marcados: o mesmo, se livre; ate 10 min depois do que o cliente pediu; senao, 409. */
    private OffsetDateTime fitInAgenda(Professional professional, Establishment establishment, OffsetDateTime wanted,
                                       OffsetDateTime fitted, List<ServiceItem> items) {
        HandsOn mine = HandsOn.of(items);
        List<AgendaSlot> booked = attendanceService.agendaSlots(professional.getId());
        if (!mine.collides(fitted, booked)) {
            return fitted;
        }
        List<AgendaSlot> busy = new java.util.ArrayList<>(booked);
        cutRequestRepository.findByProfessionalIdAndStatusOrderByCreatedAtAsc(professional.getId(), CutRequestStatus.PENDING).stream()
                .filter(c -> c.getDesiredTime() != null).map(CutRequestServiceImpl::slotsOf).forEach(busy::addAll);
        return QueueUtils.firstFree(wanted, wanted.plusMinutes(CROSSING_TOLERANCE_MINUTES), mine, busy,
                        t -> isBookable(establishment, t, totalMinutesOf(items)))
                .orElseThrow(com.ospaulos.vupth.domain.attendance.exception.AgendaSlotTakenException::new);
    }

    private static List<AgendaSlot> slotsOf(CutRequest cut) {
        return HandsOn.of(cut.getServiceItems()).at(cut.getDesiredTime());
    }

    /** Um horario para onde o pedido pode andar: no futuro e com a loja aberta do inicio ao fim. */
    private boolean isBookable(Establishment establishment, OffsetDateTime start, int minutes) {
        return start.isAfter(OffsetDateTime.now(clock)) && attendanceService.fitsStoreHours(establishment, start, minutes);
    }

    @Override
    public int closeForTakenSlot(UUID professionalId, UUID clientId, OffsetDateTime start, HandsOn handsOn) {
        List<CutRequest> pending = cutRequestRepository
                .findByProfessionalIdAndStatusOrderByCreatedAtAsc(professionalId, CutRequestStatus.PENDING).stream()
                .filter(c -> c.getDesiredTime() != null).toList();
        // quem pediu primeiro escolhe primeiro: os que cruzam andam na ordem do pedido, entre os marcados e os pedidos que ficam
        List<CutRequest> crossed = pending.stream()
                .filter(c -> !c.getClient().getId().equals(clientId)
                        && handsOn.collides(start, slotsOf(c)))
                .toList();
        if (crossed.isEmpty()) {
            return 0;
        }
        List<AgendaSlot> busy = new java.util.ArrayList<>(attendanceService.agendaSlots(professionalId));
        busy.addAll(handsOn.at(start));
        pending.stream().filter(c -> !crossed.contains(c)).map(CutRequestServiceImpl::slotsOf).forEach(busy::addAll);
        int closed = 0;
        for (CutRequest cut : crossed) {
            if (!stillPending(cut.getId())) {
                continue;
            }
            // os 10 min valem no total, do que o cliente pediu; pedido de antes da coluna conta do horario que tem
            OffsetDateTime asked = cut.getRequestedTime() != null ? cut.getRequestedTime() : cut.getDesiredTime();
            if (cut.getRequestedTime() == null) {
                cut.setRequestedTime(asked);
            }
            java.util.Optional<OffsetDateTime> moved = QueueUtils.firstFree(cut.getDesiredTime(),
                    asked.plusMinutes(CROSSING_TOLERANCE_MINUTES), HandsOn.of(cut.getServiceItems()), busy,
                    t -> isBookable(cut.getEstablishment(), t, totalMinutesOf(cut.getServiceItems())));
            if (moved.isPresent()) {
                log.info("[CutRequest] move — id={} {} -> {} (horario ocupado)", cut.getId(), cut.getDesiredTime(), moved.get());
                cut.setDesiredTime(moved.get());
                cut.setExpiresAt(moved.get()); // o pedido com horario vence nele (expiresAtFor)
                cutRequestRepository.save(cut);
                busy.addAll(slotsOf(cut));
                continue;
            }
            cut.setStatus(CutRequestStatus.EXPIRED);
            cut.setRespondedAt(OffsetDateTime.now(clock));
            cutRequestRepository.save(cut);
            notifySlotTaken(cut);
            closed++;
            log.info("[CutRequest] close — id={} PENDING -> EXPIRED (horario ocupado por outra pessoa)", cut.getId());
        }
        return closed;
    }

    /**
     * O cliente sabe na hora (WS + push) e e levado a escolher outro. Continua {@code CUT_EXPIRED}, que o app ja instalado entende e
     * tira da espera; o {@code reason} diz que foi o horario. O profissional nao recebe push: so o card sai da tela dele.
     */
    private void notifySlotTaken(CutRequest cut) {
        String message = "O horário de " + formatDay(cut.getDesiredTime(), cut.getEstablishment().zone()).replace(" as ", " às ")
                + " acabou de ser ocupado. Escolha outro.";
        queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                "CUT_EXPIRED", null, cut.getEstablishment().getId(), message)
                .withCutRequestId(cut.getId()).withReason(SLOT_TAKEN));
        pushPublisher.notifyUser(cut.getClient().getId(), "Horário ocupado", message,
                Map.of("type", "CUT_EXPIRED",
                        "reason", SLOT_TAKEN,
                        "cutRequestId", String.valueOf(cut.getId()),
                        "professionalId", String.valueOf(cut.getProfessional().getId()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));
        queuePublisher.notifyClient(cut.getProfessional().getId(), QueueNotification.of(
                "CUT_EXPIRED", null, cut.getEstablishment().getId(),
                "Um pedido deixou de valer: o horário foi ocupado.")
                .withCutRequestId(cut.getId()).withReason(SLOT_TAKEN));
    }

    @Override
    public int refuseForRemovedService(UUID serviceItemId) {
        int refused = 0;
        for (CutRequest cut : cutRequestRepository.findPendingWithService(serviceItemId)) {
            if (!stillPending(cut.getId())) {
                continue;
            }
            cut.setStatus(CutRequestStatus.REFUSED);
            cut.setRespondedAt(OffsetDateTime.now(clock));
            cutRequestRepository.save(cut);
            String message = "O serviço que você pediu não está mais disponível. Escolha outro.";
            queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                    "CUT_REFUSED", null, cut.getEstablishment().getId(), message).withCutRequestId(cut.getId()));
            pushPublisher.notifyUser(cut.getClient().getId(), "Pedido de atendimento recusado", message,
                    Map.of("type", "CUT_REFUSED",
                            "cutRequestId", String.valueOf(cut.getId()),
                            "establishmentId", String.valueOf(cut.getEstablishment().getId())));
            refused++;
        }
        log.info("[CutRequest] refuse — servico={} apagado, {} pendentes recusados", serviceItemId, refused);
        return refused;
    }

    @Override
    public int expireDueCutRequests() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<CutRequest> due = cutRequestRepository.findByStatusAndExpiresAtBefore(CutRequestStatus.PENDING, now);
        if (due.isEmpty()) {
            return 0;
        }
        int expired = 0;
        for (CutRequest cut : due) {
            if (!stillPending(cut.getId())) {
                continue; // aceito, recusado ou cancelado neste instante
            }
            expired++;
            cut.setStatus(CutRequestStatus.EXPIRED);
            cut.setRespondedAt(now);
            cutRequestRepository.save(cut);
            notifyExpired(cut);
            log.info("[CutRequest] expire — id={} PENDING -> EXPIRED (expiresAt={})", cut.getId(), cut.getExpiresAt());
        }
        return expired;
    }

    /**
     * Quando o pedido vence (DEC-27 com a emenda pedido-vence-no-horario, Andre 10/10: "o pedido dura ate
     * o horario de interesse ou ate o profissional aceitar"). Nunca fica sem vencimento:
     * <ul>
     *   <li>com {@code desiredTime} (hoje ou outro dia): vence no horario pedido;</li>
     *   <li>sem horario, profissional em Fora ("assim que abrir"): vence as 23:59 de hoje, no fuso da loja;</li>
     *   <li>sem horario, profissional em expediente: {@value #VALIDITY_MINUTES} min.</li>
     * </ul>
     */
    static OffsetDateTime expiresAtFor(OffsetDateTime desiredTime, OffsetDateTime now,
                                       ProfessionalStatus professionalStatus, java.time.ZoneId zone) {
        if (desiredTime != null) {
            return desiredTime;
        }
        OffsetDateTime fiveMinutes = now.plusMinutes(VALIDITY_MINUTES);
        if (professionalStatus == ProfessionalStatus.OFF) {
            // Pedido feito nos ultimos minutos do dia nao nasce vencido: vale pelo menos os 5 min.
            OffsetDateTime endOfDay = BusinessClock.at(BusinessClock.dateAt(now, zone), END_OF_DAY, zone);
            return endOfDay.isAfter(fiveMinutes) ? endOfDay : fiveMinutes;
        }
        return fiveMinutes;
    }

    /** O "assim que abrir" com o profissional em Fora vale ate aqui, no dia do pedido. */
    static final java.time.LocalTime END_OF_DAY = java.time.LocalTime.of(23, 59);

    /** Venceu quando a hora chega: as 14:00:00 um pedido para as 14:00 ja nao vale. */
    static boolean isExpired(CutRequest cut, OffsetDateTime now) {
        return cut.getExpiresAt() != null && !now.isBefore(cut.getExpiresAt());
    }

    /** Vencimento (pelo timer ou pelo aceite atrasado): avisa o cliente (WS + push) e tira o card do profissional (WS). */
    private void notifyExpired(CutRequest cut) {
        String message = cut.getDesiredTime() != null
                ? "O horário pedido passou sem resposta do profissional."
                : "Seu pedido de atendimento expirou sem resposta do profissional.";
        queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                "CUT_EXPIRED", null, cut.getEstablishment().getId(), message).withCutRequestId(cut.getId()));
        pushPublisher.notifyUser(cut.getClient().getId(), "Pedido de atendimento expirado",
                cut.getDesiredTime() != null ? message : "Ninguém respondeu a tempo. Tente novamente quando a loja abrir.",
                Map.of("type", "CUT_EXPIRED",
                        "cutRequestId", String.valueOf(cut.getId()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));
        if (cut.getProfessional() != null) {
            queuePublisher.notifyClient(cut.getProfessional().getId(), QueueNotification.of(
                    "CUT_EXPIRED", null, cut.getEstablishment().getId(),
                    "Um pedido de atendimento venceu.").withCutRequestId(cut.getId()));
        }
    }

    private static final java.time.format.DateTimeFormatter DAY_AND_TIME =
            java.time.format.DateTimeFormatter.ofPattern("dd/MM 'as' HH:mm");

    /** "10/10 as 14:30", no fuso da loja — o texto do aviso do agendamento. */
    static String formatDay(OffsetDateTime at, java.time.ZoneId zone) {
        return BusinessClock.format(at, DAY_AND_TIME, zone);
    }

    /** O pedido e para um dia depois de hoje (no fuso da loja)? Sem dia = hoje. */
    static boolean isForAnotherDay(OffsetDateTime desiredTime, OffsetDateTime now, java.time.ZoneId zone) {
        return desiredTime != null && BusinessClock.dateAt(desiredTime, zone).isAfter(BusinessClock.dateAt(now, zone));
    }

    /** Trava o pedido e confere o estado gravado: dois toques em aceitar ao mesmo tempo criavam dois atendimentos. */
    private void requireStillPending(UUID cutRequestId) {
        cutRequestRepository.lockStatus(cutRequestId).filter(status -> !CutRequestStatus.PENDING.name().equals(status))
                .ifPresent(status -> {
                    throw new CutRequestNotPendingException(cutRequestId, status);
                });
    }

    private boolean stillPending(UUID cutRequestId) {
        return cutRequestRepository.lockStatus(cutRequestId).map(CutRequestStatus.PENDING.name()::equals).orElse(true);
    }

    /** Aceito, vira agendamento: pedido para outro dia ou, para quem so usa agenda (DEC-484), qualquer pedido com horario. */
    static boolean becomesAppointment(Professional professional, OffsetDateTime desiredTime, OffsetDateTime now,
                                      java.time.ZoneId zone) {
        return isForAnotherDay(desiredTime, now, zone) || desiredTime != null && isAgendaOnly(professional);
    }

    private static boolean isAgendaOnly(Professional professional) {
        return professional != null && professional.getOperationMode()
                == com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY;
    }

    /** Carrega o pedido (eager nos serviceItems), valida dono e estado PENDING. */
    private CutRequest loadOwnedPending(UUID cutRequestId, UUID professionalId) {
        CutRequest cut = cutRequestRepository.findByIdEager(cutRequestId)
                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException(
                        "cut request not found: " + cutRequestId));
        if (cut.getProfessional() == null || !cut.getProfessional().getId().equals(professionalId)) {
            throw new EstablishmentAccessDeniedException("You can only decide cut requests directed to you.");
        }
        if (cut.getStatus() != CutRequestStatus.PENDING) {
            throw new CutRequestNotPendingException(cutRequestId, String.valueOf(cut.getStatus()));
        }
        return cut;
    }

    /**
     * Aplica ao atendimento o cupom que veio no pedido. O aceite do profissional nao pode falhar porque o cupom deixou de valer
     * (venceu, foi usado em outro corte): nesse caso o corte sai no preco cheio e o cliente e avisado. Sem cupom, devolve true.
     */
    private boolean applyCoupon(CutRequest cut, Attendance attendance) {
        if (cut.getCouponCampaignId() == null || couponService == null) {
            return true;
        }
        try {
            couponService.apply(attendance, cut.getCouponCampaignId());
            return true;
        } catch (com.ospaulos.vupth.domain.campaign.exception.CampaignException e) {
            log.warn("[CutRequest] cupom nao aplicado no aceite — id={} campaign={}: {}",
                    cut.getId(), cut.getCouponCampaignId(), e.getMessage());
            return false;
        }
    }

    /**
     * DEC-460: dia liberado nao recebe solicitacao (o cliente marca direto). DEC-461 (opcao A, altera a DEC-302): folga e todo
     * dia fechado na semana montada, e nao recebe solicitacao; ele abre o dia a mao ({@code /professional/me/hours/open}) ou
     * abre a loja no dia (DEC-456). "Solicitar" fica para quem nao montou a semana. Sem horario ("assim que abrir"), segue.
     * O encaixe (DEC-190) tem rota propria e nao passa aqui.
     */
    static void rejectIfDayNotRequestable(Professional professional, OffsetDateTime desiredTime) {
        if (desiredTime == null) {
            return;
        }
        java.time.LocalDate date = BusinessClock.dateAt(desiredTime, professional.zone());
        if (professional.isAgendaReleasedOn(date)) {
            DayHours effective = professional.getEffectiveHours().on(date);
            if (effective == null || !effective.closed()) { // dia em que a loja fecha nao e liberado de fato
                throw com.ospaulos.vupth.domain.attendance.exception.CutRequestDayException.released(date);
            }
        }
        if (professional.isDayOffOn(date)) {
            throw com.ospaulos.vupth.domain.attendance.exception.CutRequestDayException.dayOff(date);
        }
    }

    /**
     * O dia do horario pedido esta fechado na agenda do profissional (a dele ou a da loja)? Sem horario pedido, nao.
     * abrir-dia-sem-semana: sem a semana montada, todo dia depois de hoje que ele nao abriu tambem conta como nao liberado; para quem
     * so usa agenda, hoje tambem (DEC-484).
     */
    static boolean isAgendaClosedOn(Professional professional, OffsetDateTime desiredTime) {
        if (desiredTime == null) {
            return false;
        }
        java.time.LocalDate date = BusinessClock.dateAt(desiredTime, professional.zone());
        if (professional.hasClosedAgendaOn(date)) {
            return true; // DEC-583: fechou o dia para clientes novos
        }
        if (!professional.getWorkingHours().isConfigured() && !professional.isAgendaReleasedOn(date)
                && (date.isAfter(BusinessClock.today(professional.zone())) || isAgendaOnly(professional))) {
            return true;
        }
        DayHours day = professional.getEffectiveHours().on(date);
        return day != null && day.closed();
    }

    /**
     * Aceitar o pedido de um dia sem agenda libera aquele dia: o profissional ganha uma excecao de data com o horario da loja
     * (24 h se a loja nao configurou). Loja fechada naquele dia nao e aberta aqui: a intencao recusa pelo horario da loja.
     */
    private void openAgendaDay(CutRequest cut) {
        Professional professional = cut.getProfessional();
        java.time.LocalDate date = BusinessClock.dateAt(cut.getDesiredTime(), professional.zone());
        DayHours current = professional.getEffectiveHours().on(date);
        if (professional.isAgendaOpenOn(date) && (current == null || !current.closed())) {
            return; // ja aberto; fechado so no toggle (DEC-583), o aceite nao o religa nem troca o horario dele
        }
        DayHours store = cut.getEstablishment().getBusinessHours().on(date);
        if (store != null && store.closed()) {
            return;
        }
        DayHours hours = store != null ? store : DayHours.open(java.time.LocalTime.MIDNIGHT, java.time.LocalTime.MIDNIGHT);
        professional.applyWorkingHours(professional.getWorkingHours().withOpenDay(date, hours, BusinessClock.today(professional.zone())));
        professionalRepository.save(professional);
        log.info("[CutRequest] agenda aberta pelo aceite — professional={} dia={}", professional.getId(), date);
    }

    /** DEC-302: cruzamento de horario ate aqui e ajustado sem aviso; acima, vence quem pediu primeiro. */
    static final int CROSSING_TOLERANCE_MINUTES = 10;

    /** O total, com o tempo agindo: so para caber antes do fechamento. */
    private static int totalMinutesOf(List<ServiceItem> items) {
        return items == null ? 0 : items.stream().filter(java.util.Objects::nonNull)
                .mapToInt(si -> si.getEstimatedMinutes() != null ? si.getEstimatedMinutes() : 0).sum();
    }

    /**
     * DEC-302: encaixa o horario pedido entre os pedidos pendentes de dia sem agenda do mesmo profissional. Cruzou ate
     * {@value #CROSSING_TOLERANCE_MINUTES} min: o novo pedido anda para depois do outro (no total, ate 10 min do pedido); nunca para antes (DEC-515).
     * Acima disso: 409 {@code AGENDA_SLOT_REQUESTED}.
     */
    OffsetDateTime fitAmongRequests(UUID professionalId, OffsetDateTime wanted, HandsOn mine) {
        List<CutRequest> held = cutRequestRepository
                .findByProfessionalIdAndStatusAndAgendaRequestedTrue(professionalId, CutRequestStatus.PENDING).stream()
                .filter(c -> c.getDesiredTime() != null)
                .toList();
        OffsetDateTime start = wanted;
        for (int round = 0; round <= 2 * held.size(); round++) {
            CutRequest hit = null;
            for (CutRequest c : held) {
                if (mine.collides(start, slotsOf(c))) {
                    hit = c;
                    break;
                }
            }
            if (hit == null) {
                return start;
            }
            OffsetDateTime hitStart = hit.getDesiredTime();
            OffsetDateTime moved = QueueUtils.assignAgendaSlot(start, mine, slotsOf(hit));
            if (java.time.Duration.between(wanted, moved).toMinutes() > CROSSING_TOLERANCE_MINUTES) {
                throw new com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException(hitStart);
            }
            start = moved;
        }
        throw new com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException(wanted);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CutRequestResponse> acceptPreview(UUID cutRequestId, UUID professionalId) {
        CutRequest cut = loadOwnedPending(cutRequestId, professionalId);
        List<CutRequestResponse> entering = new java.util.ArrayList<>();
        entering.add(CutRequestResponse.fromEntity(cut));
        sameDayRequests(cut).forEach(c -> entering.add(CutRequestResponse.fromEntity(c)));
        return entering;
    }

    /** Os outros pedidos pendentes de dia sem agenda no mesmo dia do pedido, pelo horario. Vazio se o pedido nao abre dia. */
    private List<CutRequest> sameDayRequests(CutRequest cut) {
        if (!cut.isAgendaRequested() || !becomesAppointment(cut.getProfessional(), cut.getDesiredTime(), OffsetDateTime.now(clock), cut.getEstablishment().zone())) {
            return List.of();
        }
        java.time.ZoneId zone = cut.getEstablishment().zone();
        java.time.LocalDate day = BusinessClock.dateAt(cut.getDesiredTime(), zone);
        return cutRequestRepository
                .findByProfessionalIdAndStatusAndAgendaRequestedTrue(cut.getProfessional().getId(), CutRequestStatus.PENDING).stream()
                .filter(c -> !c.getId().equals(cut.getId()) && c.getDesiredTime() != null
                        && BusinessClock.dateAt(c.getDesiredTime(), zone).equals(day))
                .sorted(java.util.Comparator.comparing(CutRequest::getDesiredTime))
                .toList();
    }

    @Override
    public CutRequestResponse cancelByClient(UUID cutRequestId, UUID clientId) {
        CutRequest cut = cutRequestRepository.findByIdEager(cutRequestId)
                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("cut request not found: " + cutRequestId));
        if (cut.getClient() == null || !cut.getClient().getId().equals(clientId)) {
            throw new EstablishmentAccessDeniedException("You can only cancel your own cut requests.");
        }
        if (cut.getStatus() != CutRequestStatus.PENDING) {
            throw new CutRequestNotPendingException(cutRequestId, String.valueOf(cut.getStatus()));
        }
        requireStillPending(cutRequestId);
        cut.setStatus(CutRequestStatus.CANCELLED);
        cut.setRespondedAt(OffsetDateTime.now(clock));
        CutRequest saved = cutRequestRepository.save(cut);
        queuePublisher.notifyClient(cut.getProfessional().getId(), QueueNotification.of(
                "CUT_CANCELLED", null, cut.getEstablishment().getId(),
                "O cliente cancelou o pedido de atendimento.").withCutRequestId(cut.getId()));
        log.info("[CutRequest] cancel — id={} PENDING -> CANCELLED (cliente)", cutRequestId);
        return CutRequestResponse.fromEntity(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CutRequestResponse> listPendingForClient(UUID clientId) {
        return cutRequestRepository.findByClientIdAndStatusOrderByCreatedAtAsc(clientId, CutRequestStatus.PENDING).stream()
                .map(CutRequestResponse::fromEntity).toList();
    }

    @Override
    public int expireRequestsForOpenedDays(UUID professionalId) {
        List<CutRequest> pending = cutRequestRepository
                .findByProfessionalIdAndStatusAndAgendaRequestedTrue(professionalId, CutRequestStatus.PENDING);
        if (pending.isEmpty()) {
            return 0;
        }
        Professional professional = pending.get(0).getProfessional();
        OffsetDateTime now = OffsetDateTime.now(clock);
        int expired = 0;
        for (CutRequest cut : pending) {
            if (cut.getDesiredTime() == null || isAgendaClosedOn(professional, cut.getDesiredTime())
                    || !stillPending(cut.getId())) {
                continue;
            }
            cut.setStatus(CutRequestStatus.EXPIRED);
            cut.setRespondedAt(now);
            cutRequestRepository.save(cut);
            notifyAgendaOpened(cut);
            expired++;
            log.info("[CutRequest] expire — id={} PENDING -> EXPIRED (agenda do dia aberta pelo profissional)", cut.getId());
        }
        return expired;
    }

    /** O aviso da primeira solicitacao sem agenda: libere a agenda (o app leva direto a ela). */
    private void notifyAgendaRelease(CutRequest cut) {
        UUID profId = cut.getProfessional().getId();
        String message = "Um cliente tentou agendar em um dia sem agenda. Libere a agenda da próxima semana.";
        queuePublisher.notifyClient(profId, QueueNotification.of(
                "AGENDA_RELEASE_PROMPT", null, cut.getEstablishment().getId(), message).withCutRequestId(cut.getId()));
        pushPublisher.notifyUser(profId, "Libere a sua agenda", message,
                Map.of("type", "AGENDA_RELEASE_PROMPT",
                        "target", "agenda",
                        "cutRequestId", String.valueOf(cut.getId()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));
    }

    /** O profissional abriu o dia sem aceitar: o cliente agenda direto; o card sai da tela do profissional. */
    private void notifyAgendaOpened(CutRequest cut) {
        String message = "A agenda do dia " + formatDay(cut.getDesiredTime(), cut.getEstablishment().zone()).substring(0, 5)
                + " foi aberta. Agende direto, sem esperar resposta.";
        queuePublisher.notifyClient(cut.getClient().getId(), QueueNotification.of(
                "AGENDA_OPENED", null, cut.getEstablishment().getId(), message).withCutRequestId(cut.getId()));
        pushPublisher.notifyUser(cut.getClient().getId(), "Agenda aberta", message,
                Map.of("type", "AGENDA_OPENED",
                        "cutRequestId", String.valueOf(cut.getId()),
                        "professionalId", String.valueOf(cut.getProfessional().getId()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId())));
        queuePublisher.notifyClient(cut.getProfessional().getId(), QueueNotification.of(
                "CUT_EXPIRED", null, cut.getEstablishment().getId(),
                "Um pedido de agendamento deixou de valer: a agenda do dia foi aberta.").withCutRequestId(cut.getId()));
    }

    /** Texto do push da solicitacao de agendamento: quem pediu, para quando, e o que o aceite faz. */
    static String scheduleRequestPushBody(String clientName, OffsetDateTime desiredTime, java.time.ZoneId zone) {
        String who = clientName == null || clientName.isBlank() ? "Um cliente" : clientName.trim();
        return who + " solicitou agendamento para " + formatDay(desiredTime, zone) + ". Aceitar abre a agenda desse dia.";
    }

    /** Texto do push do pedido de atendimento: "[nome] pediu um atendimento" (push-com-acoes); sem nome, "Um cliente". */
    static String requestPushBody(String clientName) {
        String who = clientName == null || clientName.isBlank() ? "Um cliente" : clientName.trim();
        return who + " pediu um atendimento. Aceite ou recuse antes de expirar.";
    }

    /** Avisa o profissional (WS pessoal + push) que ha um pedido de corte aguardando decisao. */
    private void notifyProfessional(CutRequest cut) {
        UUID profId = cut.getProfessional().getId(); // == user id (MapsId)
        queuePublisher.notifyClient(profId, QueueNotification.of(
                "CUT_REQUESTED", null, cut.getEstablishment().getId(),
                "Um cliente solicitou um atendimento — aceite ou recuse.").withCutRequestId(cut.getId()));
        String clientName = cut.getClient().getFirstName();
        boolean named = clientName != null && !clientName.isBlank();
        boolean scheduling = cut.isAgendaRequested()
                && becomesAppointment(cut.getProfessional(), cut.getDesiredTime(), OffsetDateTime.now(clock), cut.getEstablishment().zone());
        pushPublisher.notifyUser(profId, scheduling ? "Solicitação de agendamento" : "Novo pedido de atendimento",
                scheduling ? scheduleRequestPushBody(clientName, cut.getDesiredTime(), cut.getEstablishment().zone()) : requestPushBody(clientName),
                Map.of("type", "CUT_REQUESTED",
                        "cutRequestId", String.valueOf(cut.getId()),
                        "establishmentId", String.valueOf(cut.getEstablishment().getId()),
                        "clientName", named ? clientName.trim() : ""));
    }
}
