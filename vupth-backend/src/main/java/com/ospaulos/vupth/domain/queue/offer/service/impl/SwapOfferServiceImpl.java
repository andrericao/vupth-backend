package com.ospaulos.vupth.domain.queue.offer.service.impl;

import com.ospaulos.vupth.api.queue.offer.dto.request.SwapOfferCreateRequest;
import com.ospaulos.vupth.api.queue.offer.dto.response.SwapOfferResponse;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.exception.ServiceItemNotOfProfessionalException;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.client.exception.ClientNotFoundException;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferAlreadyOpenException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotAllowedException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotFoundException;
import com.ospaulos.vupth.domain.queue.offer.model.SwapOffer;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.offer.service.SwapOfferService;
import com.ospaulos.vupth.domain.queue.service.QueueService;
import com.ospaulos.vupth.domain.queue.swap.SwapDurationRule;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapDurationIncompatibleException;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Oferta ABERTA de troca de posicao (Client C13). Cobre os dois lados do modelo:
 * <ul>
 *   <li><b>Fatia 1</b> — solicitante NA fila (posicao explicita): o aceite troca os
 *       {@code scheduledTime} dos dois, 1-por-1 (mesmo padrao do #42).</li>
 *   <li><b>Fatia 2</b> — solicitante FORA da fila (posicao implicita = fim, so {@code EARLIER}):
 *       no aceite quem aceitou vai pro FIM e o solicitante nasce na vaga cedida.</li>
 * </ul>
 * Ver {@link SwapOfferService}.
 */
@Slf4j
@Service
@AllArgsConstructor
@Transactional
public class SwapOfferServiceImpl implements SwapOfferService {

    private final SwapOfferRepository swapOfferRepository;
    private final AttendanceRepository attendanceRepository;
    private final ProfessionalRepository professionalRepository;
    private final ClientRepository clientRepository;
    private final ServiceItemRepository serviceItemRepository;
    private final AttendanceService attendanceService;
    private final QueueService queueService;
    private final QueueWebSocketPublisher publisher;
    private final PushNotificationPublisher pushPublisher;
    private final com.ospaulos.vupth.domain.queue.lifecycle.SwapLifecycleService swapLifecycle;
    private final com.ospaulos.vupth.domain.queue.service.ClientWaitCalculator clientWaitCalculator;
    private final com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferNoticeRepository noticeRepository;
    private final com.ospaulos.vupth.domain.queue.offer.service.SwapOfferWaveService waves;

    /** DEC-294 (8): o aviso da hora de estar na loja so para quem esta a menos de 1 hora do atendimento. */
    static final int ARRIVAL_NOTICE_HORIZON_MIN = 60;
    /** DEC-294 (6): a folga do "Esteja na loja em N minutos". */
    static final int ARRIVAL_SLACK_MIN = 5;

    @Override
    public SwapOfferResponse create(SwapOfferCreateRequest request, UUID requesterClientId) {
        log.info("[SwapOffer] create — attendance={} professional={} direction={} by client={}",
                request.attendanceId(), request.professionalId(), request.direction(), requesterClientId);

        boolean inQueue = request.attendanceId() != null;
        boolean outOfQueue = request.professionalId() != null;
        if (inQueue == outOfQueue) {
            throw new SwapOfferNotAllowedException(
                    "Informe attendanceId (na fila) OU professionalId (fora da fila), nunca ambos.");
        }

        if (outOfQueue) {
            return createFromOutsideQueue(request, requesterClientId);
        }

        Attendance attendance = attendanceRepository.findByIdEager(request.attendanceId())
                .orElseThrow(() -> new AttendanceNotFoundException(request.attendanceId()));

        if (attendance.getClient() == null || !attendance.getClient().getId().equals(requesterClientId)) {
            throw new EstablishmentAccessDeniedException("You can only publish swap offers for your own attendance.");
        }
        if (attendance.getStatus() != AttendanceStatus.SCHEDULED) {
            throw new SwapOfferNotAllowedException(
                    "Só um atendimento aguardando (SCHEDULED) pode ofertar troca. Status atual: "
                            + attendance.getStatus());
        }
        expireOrphansOf(requesterClientId);
        // pedido-de-troca-vale-so-para-o-corte (André, 08/11): um pedido aberto por atendimento
        if (!swapOfferRepository.findByRequesterAttendanceAndStatus(attendance.getId(), SwapOfferStatus.OPEN).isEmpty()) {
            throw new SwapOfferAlreadyOpenException();
        }

        SwapOffer offer = new SwapOffer();
        offer.setRequesterClient(attendance.getClient());
        offer.setProfessional(attendance.getProfessional());
        offer.setEstablishment(attendance.getEstablishment());
        offer.setRequesterAttendance(attendance);
        offer.setDirection(request.direction());
        offer.setStatus(SwapOfferStatus.OPEN);
        offer.setCreatedAt(OffsetDateTime.now());
        offer = swapOfferRepository.save(offer);

        notifyEligible(offer);

        log.info("[SwapOffer] create — oferta {} publicada (OPEN, {})", offer.getId(), request.direction());
        return withOfferedTime(offer);
    }

    /**
     * Fatia 2 — o solicitante ainda NAO esta na fila: publica {@code {professionalId, serviceItemIds,
     * direction: EARLIER}} e fica com posicao implicita = FIM (por isso a oferta e visivel a todos que
     * estao na fila: todos estao a frente do fim). Os servicos vem agora porque o atendimento so nasce
     * no aceite — e nasce com a duracao ja escolhida, que a fila precisa para recalcular os ETAs.
     */
    private SwapOfferResponse createFromOutsideQueue(SwapOfferCreateRequest request, UUID requesterClientId) {
        // Quem esta fora da fila esta, por definicao, atras de todo mundo: so faz sentido ADIANTAR.
        if (request.direction() != SwapOfferDirection.EARLIER) {
            throw new SwapOfferNotAllowedException(
                    "Fora da fila a posição implícita é o fim, então só cabe a direção EARLIER.");
        }

        Professional professional = professionalRepository
                .findByIdWithBaseUserAndEstablishment(request.professionalId())
                .orElseThrow(() -> new ProfessionalNotFoundException(request.professionalId()));
        Establishment establishment = professional.getEstablishment();
        if (establishment == null) {
            throw new SwapOfferNotAllowedException("Este profissional não está vinculado a um estabelecimento.");
        }

        // DEC-289: a espera de quem pede de fora da fila e 30, 60 ou 120 minutos
        if (request.waitMinutes() != null && !SwapOfferCreateRequest.WAIT_OPTIONS.contains(request.waitMinutes())) {
            throw new SwapOfferNotAllowedException("Escolha quanto você espera: 30, 60 ou 120 minutos.");
        }
        if (request.serviceItemIds() == null || request.serviceItemIds().isEmpty()) {
            throw new ServiceItemNotFoundException();
        }
        List<ServiceItem> serviceItems = serviceItemRepository.findAllById(request.serviceItemIds());
        if (serviceItems.size() != request.serviceItemIds().size()) {
            throw new ServiceItemNotFoundException();
        }
        // Invariante servico<->profissional (BUG8c, mesma do createAttendance): todo item e do prof.
        for (ServiceItem item : serviceItems) {
            if (item.getProfessional() == null
                    || !professional.getId().equals(item.getProfessional().getId())) {
                throw new ServiceItemNotOfProfessionalException(item.getId(), professional.getId());
            }
        }

        Client client = clientRepository.findById(requesterClientId)
                .orElseThrow(() -> new ClientNotFoundException(requesterClientId));

        // Ja estar na fila deste profissional torna a posicao implicita mentirosa — nesse caso a
        // oferta correta e a de DENTRO da fila ({attendanceId, direction}).
        boolean alreadyInQueue = attendanceRepository
                .findWaitingQueueByProfessionalAndEstablishment(professional.getId(), establishment.getId())
                .stream()
                .anyMatch(a -> a.getClient() != null && a.getClient().getId().equals(requesterClientId));
        if (alreadyInQueue) {
            throw new SwapOfferNotAllowedException(
                    "Você já está na fila deste profissional — publique a oferta com o seu attendanceId.");
        }
        expireOrphansOf(requesterClientId);
        // de fora da fila: um pedido aberto por cliente e profissional (ainda nao ha atendimento)
        boolean openOutside = swapOfferRepository.findByRequesterClientAndStatus(requesterClientId, SwapOfferStatus.OPEN).stream()
                .anyMatch(o -> !o.isFromQueue() && o.getProfessional() != null
                        && professional.getId().equals(o.getProfessional().getId()));
        if (openOutside) {
            throw new SwapOfferAlreadyOpenException();
        }

        SwapOffer offer = new SwapOffer();
        offer.setRequesterClient(client);
        offer.setProfessional(professional);
        offer.setEstablishment(establishment);
        offer.setRequesterAttendance(null); // posicao implicita = fim da fila
        offer.setServiceItems(serviceItems);
        offer.setDirection(SwapOfferDirection.EARLIER);
        offer.setStatus(SwapOfferStatus.OPEN);
        offer.setCreatedAt(OffsetDateTime.now());
        if (request.waitMinutes() != null) {
            offer.setExpiresAt(offer.getCreatedAt().plusMinutes(request.waitMinutes()));
        }
        offer = swapOfferRepository.save(offer);

        notifyEligible(offer);

        log.info("[SwapOffer] create — oferta {} publicada de FORA da fila (OPEN, EARLIER, {} servico(s))",
                offer.getId(), serviceItems.size());
        return withOfferedTime(offer);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SwapOfferResponse> listAcceptable(UUID callerClientId, UUID professionalId) {
        Professional professional = professionalRepository
                .findByIdWithBaseUserAndEstablishment(professionalId).orElse(null);
        if (professional == null || professional.getEstablishment() == null) {
            return List.of();
        }
        UUID establishmentId = professional.getEstablishment().getId();

        QueueSnapshot queue = snapshot(professionalId, establishmentId);
        Attendance callerAttendance = queue.attendanceOf(callerClientId);
        if (callerAttendance == null) {
            return List.of(); // quem nao esta na fila nao tem posicao -> nada a aceitar
        }

        final int myPos = queue.posByAttendance().get(callerAttendance.getId());
        OffsetDateTime now = OffsetDateTime.now();
        Set<UUID> refused = new HashSet<>();
        noticeRepository.findByClientIdAndRefusedAtIsNotNull(callerClientId).forEach(n -> refused.add(n.getSwapOfferId()));
        return swapOfferRepository.findByProfessionalAndStatus(professionalId, SwapOfferStatus.OPEN).stream()
                .filter(o -> o.getRequesterClient() == null
                        || !o.getRequesterClient().getId().equals(callerClientId)) // nao ofertas minhas
                .filter(o -> !refused.contains(o.getId())) // DEC-294: quem recusou deixa de ver
                .filter(o -> canSee(o, callerAttendance, myPos, queue))
                .map(o -> {
                    OffsetDateTime offered = offeredTime(o, queue, now);
                    return SwapOfferResponse.from(o, offered, false,
                            arrivalNoticeMinutes(o, callerAttendance, offered, now));
                })
                .toList();
    }

    @Override
    public List<SwapOfferResponse> listMine(UUID requesterClientId) {
        expireOrphansOf(requesterClientId);
        return swapOfferRepository.findByRequesterClientAndStatus(requesterClientId, SwapOfferStatus.OPEN)
                .stream()
                .map(this::withOfferedTime)
                .toList();
    }

    @Override
    public SwapOfferResponse accept(UUID offerId, UUID callerClientId) {
        log.info("[SwapOffer] accept — offer={} by client={}", offerId, callerClientId);

        SwapOffer offer = swapOfferRepository.findByIdEager(offerId)
                .orElseThrow(() -> new SwapOfferNotFoundException(offerId));

        // ciclo-do-pedido-de-troca (DEC-282): encerrado (ou que deixou de valer agora) -> 409 SWAP_UNAVAILABLE
        swapLifecycle.assertOfferStillValid(offer, OffsetDateTime.now());
        if (offer.getRequesterClient() != null && offer.getRequesterClient().getId().equals(callerClientId)) {
            throw new SwapOfferNotAllowedException("Você não pode aceitar a sua própria oferta.");
        }

        UUID professionalId = offer.getProfessional().getId();
        UUID establishmentId = offer.getEstablishment().getId();

        QueueSnapshot queue = snapshot(professionalId, establishmentId);
        Attendance callerAttendance = queue.attendanceOf(callerClientId);
        if (callerAttendance == null) {
            throw new SwapOfferNotAllowedException("Você precisa estar na fila deste profissional para aceitar a troca.");
        }

        int callerPos = queue.posByAttendance().get(callerAttendance.getId());
        if (!isEligible(offer, callerPos, queue)) {
            throw new SwapOfferNotAllowedException(
                    "Você não é elegível para aceitar esta oferta (posição/direção incompatível).");
        }
        // D14: ate 10 min de diferenca de duracao — senao a troca empurra todo mundo de tras.
        // DEC-294: o vizinho (indice ±1) troca com qualquer duracao — so os dois se movem, ninguem mais e afetado.
        int requesterMinutes = requesterMinutes(offer);
        int callerMinutes = callerAttendance.getEstimatedTotalMinutes();
        if (!isNeighbor(offer, callerPos, queue) && !SwapDurationRule.compatible(requesterMinutes, callerMinutes)) {
            throw new SwapDurationIncompatibleException(requesterMinutes, callerMinutes);
        }

        // O atendimento do solicitante DEPOIS da troca — e o que ele recebe na notificacao. Na fatia 1
        // e o que ja existia; na fatia 2 e o que nasce agora na vaga cedida.
        Attendance requesterAttendance = offer.isFromQueue()
                ? acceptFromQueue(offer, callerAttendance)
                : acceptFromOutsideQueue(offer, callerAttendance, queue);

        offer.setStatus(SwapOfferStatus.ACCEPTED);
        offer.setRespondedAt(OffsetDateTime.now());

        Professional professional = professionalRepository.findByIdWithBaseUser(professionalId).orElse(null);
        if (professional != null) {
            queueService.updateQueueEstimates(professional);
        }
        publisher.broadcastQueue(establishmentId);

        // Notifica os DOIS lados da troca (contrato do handoff Front-Client, secao 7).
        notifySwapParty(offer.getRequesterClient() != null ? offer.getRequesterClient().getId() : null,
                requesterAttendance, establishmentId, "SWAP_OFFER_ACCEPTED",
                "Sua oferta de troca de posição foi aceita.");
        notifySwapParty(callerClientId, callerAttendance, establishmentId, "SWAP_OFFER_ACCEPTED",
                "Troca de posição confirmada. Sua posição na fila foi atualizada.");

        // DEC-282: a oferta some da lista de quem ainda a via (os dois lados ja receberam o SWAP_OFFER_ACCEPTED)
        java.util.Set<UUID> sides = new java.util.HashSet<>();
        sides.add(callerClientId);
        if (offer.getRequesterClient() != null) {
            sides.add(offer.getRequesterClient().getId());
        }
        swapLifecycle.announceOfferClosed(offer, sides);
        // DEC-282: quem aceitou mudou de vez — se tinha um pedido ativo, o dele morre
        swapLifecycle.closeOwnRequestsOf(callerAttendance.getId(), offer.getId());

        log.info("[SwapOffer] accept — oferta {} ACCEPTED, posicoes trocadas", offerId);
        return SwapOfferResponse.from(offer, null, false, null); // quem aceitou nao ve quem pediu (DEC-294)
    }

    /**
     * Fatia 1 — os dois ja estao na fila: troca 1-por-1 dos {@code scheduledTime} (padrao do #42).
     * Ninguem mais se move.
     */
    private Attendance acceptFromQueue(SwapOffer offer, Attendance callerAttendance) {
        Attendance requesterAttendance = offer.getRequesterAttendance();
        if (requesterAttendance.getStatus() != AttendanceStatus.SCHEDULED) {
            throw new SwapOfferNotAllowedException("O solicitante não está mais aguardando na fila.");
        }

        OffsetDateTime callerSlot = callerAttendance.getScheduledTime();
        callerAttendance.setScheduledTime(requesterAttendance.getScheduledTime());
        requesterAttendance.setScheduledTime(callerSlot);
        attendanceRepository.save(callerAttendance);
        attendanceRepository.save(requesterAttendance);
        return requesterAttendance;
    }

    /**
     * Fatia 2 — o solicitante esta FORA da fila: quem aceitou <b>cede a vaga e vai pro FIM</b>
     * ({@code ultimo + 1min}, mesma aritmetica do {@code move-to-end}) e o solicitante <b>nasce na vaga
     * cedida</b>. Continua 1-por-1: so os dois se movem, os demais mantem a posicao.
     *
     * <p>A ordem importa — quem aceitou sai da vaga ANTES de o atendimento novo ser criado nela, senao
     * os dois dividiriam o mesmo {@code scheduledTime} e o meal-lock (#37) contaria a posicao errada.</p>
     */
    private Attendance acceptFromOutsideQueue(SwapOffer offer, Attendance callerAttendance, QueueSnapshot queue) {
        // Obsoleta: o solicitante entrou na fila por conta propria depois de publicar. A posicao
        // implicita (fim) deixou de valer, entao a oferta nao pode mais ser executada como esta.
        UUID requesterClientId = offer.getRequesterClient().getId();
        if (queue.clientIds().contains(requesterClientId)) {
            throw new SwapOfferNotAllowedException(
                    "O solicitante já entrou na fila por conta própria — esta oferta não vale mais.");
        }

        OffsetDateTime freedSlot = callerAttendance.getScheduledTime();

        // Quem aceitou vai pro fim (se ja era o ultimo, desce 1min sobre si mesmo — segue atras).
        Attendance last = queue.waiting().get(queue.waiting().size() - 1);
        callerAttendance.setScheduledTime(last.getScheduledTime().plusMinutes(1));
        callerAttendance.setIntent(false);   // vira espera comum no fim, igual ao move-to-end
        callerAttendance.setTargetTime(null);
        attendanceRepository.save(callerAttendance);

        Attendance created = attendanceService.createScheduledFromSwapOffer(
                offer.getProfessional(), offer.getEstablishment(), offer.getRequesterClient(),
                offer.getServiceItems(), freedSlot);
        offer.setResultingAttendance(created);

        log.info("[SwapOffer] accept — fatia 2: solicitante entrou na vaga {} (attendance={}), "
                        + "quem aceitou ({}) foi pro fim", freedSlot, created.getId(), callerAttendance.getId());
        return created;
    }

    /** Texto do push e do WebSocket a quem pediu, quando recusam o pedido (DEC-294, 7). */
    static final String REFUSED_MESSAGE =
            "Seu pedido de troca foi recusado. Você pode oferecer a troca a qualquer um da fila.";

    @Override
    public void refuse(UUID offerId, UUID callerClientId) {
        log.info("[SwapOffer] refuse — offer={} by client={}", offerId, callerClientId);
        SwapOffer offer = swapOfferRepository.findByIdEager(offerId)
                .orElseThrow(() -> new SwapOfferNotFoundException(offerId));
        swapLifecycle.assertOfferStillValid(offer, OffsetDateTime.now());
        if (offer.getRequesterClient() != null && offer.getRequesterClient().getId().equals(callerClientId)) {
            throw new SwapOfferNotAllowedException("Você não pode recusar a sua própria oferta.");
        }
        QueueSnapshot queue = snapshot(offer.getProfessional().getId(), offer.getEstablishment().getId());
        Attendance caller = queue.attendanceOf(callerClientId);
        if (caller == null) {
            throw new SwapOfferNotAllowedException("Você precisa estar na fila deste profissional para recusar a troca.");
        }
        OffsetDateTime now = OffsetDateTime.now();
        com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice notice = notice(offer.getId(), callerClientId, caller, now);
        if (notice.getRefusedAt() == null) {
            notice.setRefusedAt(now);
            noticeRepository.save(notice);
        }
        // DEC-294 (7): quem pediu e avisado uma vez por pedido (na primeira recusa), para nao virar uma sequencia de avisos
        if (offer.getRefusalPushedAt() == null && offer.getRequesterClient() != null) {
            offer.setRefusalPushedAt(now);
            swapOfferRepository.save(offer);
            UUID requesterId = offer.getRequesterClient().getId();
            UUID requesterAttendanceId = offer.getRequesterAttendance() != null ? offer.getRequesterAttendance().getId() : null;
            publisher.notifyClient(requesterId, QueueNotification.of("SWAP_OFFER_REFUSED", requesterAttendanceId,
                    offer.getEstablishment().getId(), REFUSED_MESSAGE).withSwapId(offer.getId()));
            pushPublisher.notifyUser(requesterId, "Troca de posição", REFUSED_MESSAGE, Map.of(
                    "type", "SWAP_OFFER_REFUSED",
                    "attendanceId", requesterAttendanceId != null ? requesterAttendanceId.toString() : "",
                    "swapOfferId", offer.getId().toString()));
        }
    }

    @Override
    public void markSeen(UUID offerId, UUID callerClientId) {
        SwapOffer offer = swapOfferRepository.findById(offerId)
                .orElseThrow(() -> new SwapOfferNotFoundException(offerId));
        if (offer.getRequesterClient() != null && offer.getRequesterClient().getId().equals(callerClientId)) {
            return; // quem pediu nao entra nas ondas
        }
        OffsetDateTime now = OffsetDateTime.now();
        com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice notice = notice(offerId, callerClientId, null, now);
        if (notice.getSeenAt() == null) {
            notice.setSeenAt(now);
            noticeRepository.save(notice);
        }
    }

    private com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice notice(UUID offerId, UUID clientId,
                                                                             Attendance attendance, OffsetDateTime now) {
        return noticeRepository.findBySwapOfferIdAndClientId(offerId, clientId)
                .orElseGet(() -> new com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice(
                        offerId, clientId, attendance != null ? attendance.getId() : null, now));
    }

    @Override
    public void cancel(UUID offerId, UUID requesterClientId) {
        log.info("[SwapOffer] cancel — offer={} by client={}", offerId, requesterClientId);

        SwapOffer offer = swapOfferRepository.findByIdEager(offerId)
                .orElseThrow(() -> new SwapOfferNotFoundException(offerId));

        if (offer.getRequesterClient() == null || !offer.getRequesterClient().getId().equals(requesterClientId)) {
            throw new EstablishmentAccessDeniedException("You can only cancel your own swap offers.");
        }
        if (offer.getStatus() != SwapOfferStatus.OPEN) {
            throw new com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException();
        }

        offer.setStatus(SwapOfferStatus.CANCELLED);
        offer.setRespondedAt(OffsetDateTime.now());
        swapLifecycle.announceOfferClosed(offer, java.util.Set.of());
        log.info("[SwapOffer] cancel — oferta {} CANCELLED", offerId);
    }

    @Override
    public void expireOpenOffersForAttendance(UUID attendanceId) {
        List<SwapOffer> open =
                swapOfferRepository.findByRequesterAttendanceAndStatus(attendanceId, SwapOfferStatus.OPEN);
        if (open.isEmpty()) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        for (SwapOffer offer : open) {
            offer.setStatus(SwapOfferStatus.EXPIRED);
            offer.setRespondedAt(now);
        }
        swapOfferRepository.saveAll(open);
        open.forEach(o -> swapLifecycle.announceOfferClosed(o, java.util.Set.of()));
        log.info("[SwapOffer] expireOpenOffersForAttendance — atendimento {} saiu da fila, {} oferta(s) EXPIRED",
                attendanceId, open.size());
    }

    /**
     * pedido-de-troca-vale-so-para-o-corte (André, 08/11): o pedido vive com o atendimento. Qualquer saida da fila (sair, cancelar,
     * ser removido, nao chegar, finalizar) o mata, por qualquer caminho: o de dentro da fila vence quando o atendimento deixa de
     * esperar; o de fora vence quando o cliente entra na fila daquele profissional (a posicao "fim" deixou de valer).
     */
    private void expireOrphansOf(UUID requesterClientId) {
        List<SwapOffer> orphans = swapOfferRepository.findByRequesterClientAndStatus(requesterClientId, SwapOfferStatus.OPEN).stream()
                .filter(o -> o.isFromQueue()
                        ? !WAITING.contains(o.getRequesterAttendance().getStatus())
                        : o.getProfessional() != null && attendanceRepository.existsByClient_IdAndProfessional_IdAndStatusIn(
                                requesterClientId, o.getProfessional().getId(), WAITING))
                .toList();
        if (orphans.isEmpty()) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        orphans.forEach(o -> {
            o.setStatus(SwapOfferStatus.EXPIRED);
            o.setRespondedAt(now);
        });
        swapOfferRepository.saveAll(orphans);
        orphans.forEach(o -> swapLifecycle.announceOfferClosed(o, java.util.Set.of()));
        log.info("[SwapOffer] {} pedido(s) orfao(s) do cliente {} vencido(s)", orphans.size(), requesterClientId);
    }

    private static final List<AttendanceStatus> WAITING = List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    // ─────────────────────────────────────────────────────────────
    // Horario oferecido (pedido-de-troca-traz-horario)
    // ─────────────────────────────────────────────────────────────

    private SwapOfferResponse withOfferedTime(SwapOffer offer) {
        QueueSnapshot queue = offer.isFromQueue()
                ? null : snapshot(offer.getProfessional().getId(), offer.getEstablishment().getId());
        return SwapOfferResponse.from(offer, offeredTime(offer, queue, OffsetDateTime.now()));
    }

    /**
     * Horario previsto que quem aceita passa a ter. Dentro da fila: o inicio previsto de quem pediu (a vaga dele,
     * troca 1-por-1; DEC-294: a previsao, nao a chave de ordem da fila). De fora: o fim da fila, onde quem aceita vai
     * parar (ultimo da fila + a duracao dele).
     */
    private OffsetDateTime offeredTime(SwapOffer offer, QueueSnapshot queue, OffsetDateTime now) {
        if (offer.isFromQueue()) {
            Attendance requester = offer.getRequesterAttendance();
            java.util.OptionalInt wait = clientWaitCalculator.clientWaitMinutes(requester, now);
            return wait.isPresent() ? now.plusMinutes(Math.max(0, wait.getAsInt())) : requester.getScheduledTime();
        }
        if (queue == null || queue.waiting().isEmpty()) {
            return null;
        }
        Attendance last = queue.waiting().get(queue.waiting().size() - 1);
        return last.getScheduledTime() == null ? null
                : last.getScheduledTime().plusMinutes(last.getEstimatedTotalMinutes());
    }

    // ─────────────────────────────────────────────────────────────
    // Elegibilidade (posicao x direcao)
    // ─────────────────────────────────────────────────────────────

    /**
     * O caller (na posicao {@code callerPos}) pode aceitar a oferta?
     * <ul>
     *   <li>{@code EARLIER} (solicitante quer adiantar): visivel para quem esta A FRENTE dele — ou seja,
     *       posicao do solicitante {@code >} a do caller.</li>
     *   <li>{@code LATER} (solicitante quer atrasar): visivel para quem esta ATRAS dele — posicao do
     *       solicitante {@code <} a do caller.</li>
     * </ul>
     * Oferta de FORA da fila (posicao implicita = fim, sempre EARLIER) e visivel para todos que estao
     * na fila (todos estao a frente do "fim") — a menos que o solicitante tenha entrado na fila por
     * conta propria depois de publicar, caso em que a posicao implicita deixou de valer.
     */
    private boolean isEligible(SwapOffer offer, int callerPos, QueueSnapshot queue) {
        if (!offer.isFromQueue()) {
            return offer.getDirection() == SwapOfferDirection.EARLIER
                    && !queue.clientIds().contains(offer.getRequesterClient().getId());
        }
        Integer requesterPos = queue.posByAttendance().get(offer.getRequesterAttendance().getId());
        if (requesterPos == null) {
            return false; // solicitante ja saiu da fila -> oferta obsoleta
        }
        return switch (offer.getDirection()) {
            case EARLIER -> requesterPos > callerPos;
            case LATER -> requesterPos < callerPos;
        };
    }

    /**
     * Quem ve o pedido (DEC-294): elegivel por posicao e direcao e, alem disso, o vizinho (indice ±1 de quem pediu) com
     * qualquer duracao; os demais so com ate 10 minutos de diferenca (D14/DEC-282).
     */
    private boolean canSee(SwapOffer offer, Attendance caller, int callerPos, QueueSnapshot queue) {
        return isEligible(offer, callerPos, queue)
                && (isNeighbor(offer, callerPos, queue)
                    || SwapDurationRule.compatible(requesterMinutes(offer), caller.getEstimatedTotalMinutes()));
    }

    /** Lugares sequenciais: quem pediu esta na fila e o caller esta logo antes ou logo depois dele. */
    private static boolean isNeighbor(SwapOffer offer, int callerPos, QueueSnapshot queue) {
        if (!offer.isFromQueue()) {
            return false;
        }
        Integer requesterPos = queue.posByAttendance().get(offer.getRequesterAttendance().getId());
        return requesterPos != null && Math.abs(requesterPos - callerPos) == 1;
    }

    /**
     * DEC-294 (6 e 8): o N do "Esteja na loja em N minutos" para quem ganha o lugar mais cedo ao aceitar — quem recebe
     * um pedido de dentro da fila para ADIAR (LATER: ele fica com a vaga de quem pediu, que esta na frente). N = minutos
     * ate o horario oferecido menos 5, nunca negativo. Nulo quando a previsao de quem recebe e de 60 min ou mais.
     */
    Integer arrivalNoticeMinutes(SwapOffer offer, Attendance recipient, OffsetDateTime offered, OffsetDateTime now) {
        if (!offer.isFromQueue() || offer.getDirection() != SwapOfferDirection.LATER || offered == null) {
            return null;
        }
        java.util.OptionalInt own = clientWaitCalculator.clientWaitMinutes(recipient, now);
        if (own.isEmpty() || own.getAsInt() >= ARRIVAL_NOTICE_HORIZON_MIN) {
            return null;
        }
        long untilOffered = (java.time.Duration.between(now, offered).getSeconds() + 59) / 60;
        return (int) Math.max(0, untilOffered - ARRIVAL_SLACK_MIN);
    }

    /**
     * Duracao estimada do lado do solicitante: a do atendimento dele (fatia 1) ou a soma dos servicos
     * escolhidos na oferta de fora da fila (fatia 2, o atendimento so nasce no aceite).
     */
    private static int requesterMinutes(SwapOffer offer) {
        if (offer.isFromQueue()) {
            return offer.getRequesterAttendance().getEstimatedTotalMinutes();
        }
        return offer.getServiceItems() == null ? 0 : offer.getServiceItems().stream()
                .mapToInt(item -> item.getEstimatedMinutes() != null ? item.getEstimatedMinutes() : 0)
                .sum();
    }

    /**
     * Fila viva do profissional (SCHEDULED/LATE por {@code scheduledTime}) lida UMA vez, com os
     * indices e os clientes ja mapeados — a base de toda decisao de posicao/elegibilidade.
     */
    private QueueSnapshot snapshot(UUID professionalId, UUID establishmentId) {
        List<Attendance> waiting = attendanceRepository
                .findWaitingQueueByProfessionalAndEstablishment(professionalId, establishmentId);

        Map<UUID, Integer> posByAttendance = new HashMap<>();
        Set<UUID> clientIds = new HashSet<>();
        for (int i = 0; i < waiting.size(); i++) {
            Attendance a = waiting.get(i);
            posByAttendance.put(a.getId(), i);
            if (a.getClient() != null) {
                clientIds.add(a.getClient().getId());
            }
        }
        return new QueueSnapshot(waiting, posByAttendance, clientIds);
    }

    /** Fila viva materializada: ordem, indice por atendimento e clientes presentes. */
    private record QueueSnapshot(List<Attendance> waiting,
                                 Map<UUID, Integer> posByAttendance,
                                 Set<UUID> clientIds) {

        /** Atendimento em espera do cliente informado, ou {@code null} se ele nao esta na fila. */
        Attendance attendanceOf(UUID clientId) {
            return waiting.stream()
                    .filter(a -> a.getClient() != null && a.getClient().getId().equals(clientId))
                    .findFirst()
                    .orElse(null);
        }
    }

    /**
     * Avisa quem PODE aceitar a oferta recem-publicada (o mesmo filtro da lista {@link #listAcceptable}). DEC-294 (4):
     * o WebSocket vai a todos na hora (quem esta com o app aberto ve a tela, sem push); o push sai depois, em ondas
     * ({@link com.ospaulos.vupth.domain.queue.offer.service.SwapOfferWaveService}), com o vizinho ±1 na primeira.
     * O aviso nao diz quem pediu.
     */
    private void notifyEligible(SwapOffer offer) {
        UUID establishmentId = offer.getEstablishment().getId();
        QueueSnapshot queue = snapshot(offer.getProfessional().getId(), establishmentId);
        UUID requesterId = offer.getRequesterClient() != null ? offer.getRequesterClient().getId() : null;
        OffsetDateTime now = OffsetDateTime.now();
        String message;
        if (!offer.isFromQueue()) {
            message = outOfQueueNotice(offeredTime(offer, queue, now), offer.getExpiresAt(), now);
        } else {
            message = offer.getDirection() == SwapOfferDirection.EARLIER
                    ? "Um cliente pediu para passar na sua frente na fila. Veja em Pedidos de troca."
                    : "Um cliente pediu para ficar atrás de você na fila. Veja em Pedidos de troca.";
        }

        List<com.ospaulos.vupth.domain.queue.offer.service.SwapOfferWaveService.Recipient> recipients =
                new java.util.ArrayList<>();
        for (Attendance a : queue.waiting()) {
            if (a.getClient() == null || a.getClient().getId().equals(requesterId)) {
                continue;
            }
            int pos = queue.posByAttendance().get(a.getId());
            if (!canSee(offer, a, pos, queue)) {
                continue;
            }
            publisher.notifyClient(a.getClient().getId(), QueueNotification.of("SWAP_OFFER_CREATED", a.getId(),
                    establishmentId, message).withSwapId(offer.getId()));
            recipients.add(new com.ospaulos.vupth.domain.queue.offer.service.SwapOfferWaveService.Recipient(
                    a.getClient().getId(), a.getId(), isNeighbor(offer, pos, queue)));
        }
        waves.plan(offer.getId(), recipients, message);
    }

    private static final java.time.format.DateTimeFormatter HH_MM = java.time.format.DateTimeFormatter.ofPattern("HH:mm");

    /**
     * DEC-292 (Andre, 02/12): o aviso a quem esta na fila sobre um pedido de fora da fila. HH:MM = o horario em que
     * quem aceita seria atendido (o fim da fila); N = o que falta do prazo escolhido. Nao diz que vai para o fim.
     * Sem horario estimavel, sai o "para HH:MM"; sem prazo (app antigo, vale ate o fim do dia), sai o "Vale por".
     */
    static String outOfQueueNotice(OffsetDateTime servedAt, OffsetDateTime expiresAt, OffsetDateTime now) {
        StringBuilder sb = new StringBuilder("Solicitação de troca registrada. Gostaria de adiar seu atendimento");
        if (servedAt != null) {
            sb.append(" para ").append(servedAt.atZoneSameInstant(
                    com.ospaulos.vupth.domain.shared.BusinessClock.zone()).format(HH_MM));
        }
        sb.append('?');
        if (expiresAt != null) {
            long seconds = java.time.Duration.between(now, expiresAt).getSeconds();
            long minutes = Math.max(1, (seconds + 59) / 60); // arredonda para cima: 30 min recem-criado = "30"
            sb.append(" Vale por ").append(minutes).append(minutes == 1 ? " minuto." : " minutos.");
        }
        return sb.toString();
    }

    private static final java.time.format.DateTimeFormatter HH_MM = java.time.format.DateTimeFormatter.ofPattern("HH:mm");

    /**
     * DEC-292 (Andre, 02/12): o aviso a quem esta na fila sobre um pedido de fora da fila. HH:MM = o horario em que
     * quem aceita seria atendido (o fim da fila); N = o que falta do prazo escolhido. Nao diz que vai para o fim.
     * Sem horario estimavel, sai o "para HH:MM"; sem prazo (app antigo, vale ate o fim do dia), sai o "Vale por".
     */
    static String outOfQueueNotice(OffsetDateTime servedAt, OffsetDateTime expiresAt, OffsetDateTime now) {
        StringBuilder sb = new StringBuilder("Solicitação de troca registrada. Gostaria de adiar seu atendimento");
        if (servedAt != null) {
            sb.append(" para ").append(servedAt.atZoneSameInstant(
                    com.ospaulos.vupth.domain.shared.BusinessClock.zone()).format(HH_MM));
        }
        sb.append('?');
        if (expiresAt != null) {
            long seconds = java.time.Duration.between(now, expiresAt).getSeconds();
            long minutes = Math.max(1, (seconds + 59) / 60); // arredonda para cima: 30 min recem-criado = "30"
            sb.append(" Vale por ").append(minutes).append(minutes == 1 ? " minuto." : " minutos.");
        }
        return sb.toString();
    }

    /**
     * Avisa um dos lados da troca (solicitante ou quem aceitou) no seu canal pessoal + push.
     * O {@code attendanceId} enviado e o do PROPRIO destinatario, para o app dele recarregar a posicao.
     */
    private void notifySwapParty(UUID clientId, Attendance attendance, UUID establishmentId,
                                 String type, String message) {
        notifySwapParty(clientId, attendance, establishmentId, type, message, null);
    }

    private void notifySwapParty(UUID clientId, Attendance attendance, UUID establishmentId,
                                 String type, String message, UUID offerId) {
        if (clientId == null) {
            return; // convidado (sem conta) so recebe o broadcast da fila
        }
        UUID attendanceId = attendance != null ? attendance.getId() : null;
        publisher.notifyClient(clientId, QueueNotification.of(type, attendanceId, establishmentId, message));
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("type", type);
        data.put("attendanceId", attendanceId != null ? attendanceId.toString() : "");
        if (offerId != null) {
            data.put("offerId", offerId.toString());
        }
        pushPublisher.notifyUser(clientId, "Troca de posição", message, data);
    }
}
