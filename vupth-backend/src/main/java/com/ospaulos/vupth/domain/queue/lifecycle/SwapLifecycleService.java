package com.ospaulos.vupth.domain.queue.lifecycle;

import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.model.SwapOffer;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.swap.SwapRequestStatus;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException;
import com.ospaulos.vupth.domain.queue.swap.model.QueueSwapRequest;
import com.ospaulos.vupth.domain.queue.swap.repository.QueueSwapRequestRepository;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * ciclo-do-pedido-de-troca (DEC-282, André 01/12): o pedido de troca encerra na hora e some para todos.
 *
 * <p>Formas de encerrar e onde cada uma acontece:</p>
 * <ul>
 *   <li>aceito ou cancelado: no proprio {@code accept}/{@code cancel}/{@code respond}, que chamam {@link #announceOfferClosed};</li>
 *   <li>quem pediu sai da fila (qualquer caminho) ou comeca a ser atendido: os ganchos {@code expire...ForAttendance}
 *       dos controllers e, como rede, a varredura;</li>
 *   <li>a fila ou a loja fecha: {@link #closeForProfessional} / {@link #closeForEstablishment} nos casos de uso que
 *       fecham, e a varredura;</li>
 *   <li>pedido de fora da fila sem resposta: {@link #OUTSIDE_QUEUE_TTL} (30 min), pela varredura e no aceite.</li>
 * </ul>
 * Cada encerramento manda {@code SWAP_OFFER_CLOSED} / {@code SWAP_REQUEST_CLOSED} (com {@code swapId}) pelo
 * WebSocket a quem via o pedido, para a tela tirá-lo; sem push.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class SwapLifecycleService {

    /** DEC-282: o pedido feito de fora da fila vale 30 minutos sem resposta. */
    public static final Duration OUTSIDE_QUEUE_TTL = Duration.ofMinutes(30);

    static final List<AttendanceStatus> WAITING = List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    public enum Reason { ACCEPTED, CANCELLED, LEFT_QUEUE, JOINED_QUEUE, QUEUE_CLOSED, TIMEOUT }

    private final SwapOfferRepository swapOfferRepository;
    private final QueueSwapRequestRepository swapRequestRepository;
    private final AttendanceRepository attendanceRepository;
    private final QueueWebSocketPublisher publisher;

    // ─────────────────────────────────────────────────────────────
    // Varredura (o agendador chama a cada minuto)
    // ─────────────────────────────────────────────────────────────

    /** Encerra todo pedido aberto que deixou de valer. Devolve quantos encerrou. */
    public int sweep(OffsetDateTime now) {
        int closed = 0;
        for (SwapOffer offer : swapOfferRepository.findAllByStatusEager(SwapOfferStatus.OPEN)) {
            Reason reason = offerCloseReason(offer, now);
            if (reason == null && queueClosed(offer.getProfessional(), offer.getEstablishment())) {
                reason = Reason.QUEUE_CLOSED;
            }
            if (reason != null) {
                closeOffer(offer, reason, now);
                closed++;
            }
        }
        for (QueueSwapRequest swap : swapRequestRepository.findAllByStatusEager(SwapRequestStatus.PENDING)) {
            Reason reason = requestCloseReason(swap);
            if (reason == null && queueClosed(swap.getProposer().getProfessional(), swap.getProposer().getEstablishment())) {
                reason = Reason.QUEUE_CLOSED;
            }
            if (reason != null) {
                closeRequest(swap, reason, now);
                closed++;
            }
        }
        if (closed > 0) {
            log.info("[SwapLifecycle] varredura — {} pedido(s) de troca encerrado(s)", closed);
        }
        return closed;
    }

    /** A fila do profissional fechou (fechar fila, ir para Fora, auto-fechamento): encerra os pedidos dela. */
    public void closeForProfessional(UUID professionalId) {
        if (professionalId == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        swapOfferRepository.findAllByStatusEager(SwapOfferStatus.OPEN).stream()
                .filter(o -> professionalId.equals(o.getProfessional().getId()))
                .forEach(o -> closeOffer(o, Reason.QUEUE_CLOSED, now));
        swapRequestRepository.findAllByStatusEager(SwapRequestStatus.PENDING).stream()
                .filter(s -> s.getProposer().getProfessional() != null
                        && professionalId.equals(s.getProposer().getProfessional().getId()))
                .forEach(s -> closeRequest(s, Reason.QUEUE_CLOSED, now));
    }

    /** A loja fechou: encerra os pedidos de todas as filas dela. */
    public void closeForEstablishment(UUID establishmentId) {
        if (establishmentId == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        swapOfferRepository.findAllByStatusEager(SwapOfferStatus.OPEN).stream()
                .filter(o -> establishmentId.equals(o.getEstablishment().getId()))
                .forEach(o -> closeOffer(o, Reason.QUEUE_CLOSED, now));
        swapRequestRepository.findAllByStatusEager(SwapRequestStatus.PENDING).stream()
                .filter(s -> s.getProposer().getEstablishment() != null
                        && establishmentId.equals(s.getProposer().getEstablishment().getId()))
                .forEach(s -> closeRequest(s, Reason.QUEUE_CLOSED, now));
    }

    // ─────────────────────────────────────────────────────────────
    // Na hora do aceite / da resposta
    // ─────────────────────────────────────────────────────────────

    /**
     * Antes de executar o aceite: se o pedido ja nao vale (mesmo que a varredura ainda nao tenha passado),
     * encerra agora e recusa com {@code 409 SWAP_UNAVAILABLE}.
     */
    public void assertOfferStillValid(SwapOffer offer, OffsetDateTime now) {
        if (offer.getStatus() != SwapOfferStatus.OPEN) {
            throw new SwapUnavailableException();
        }
        Reason reason = offerCloseReason(offer, now);
        if (reason != null) {
            closeOffer(offer, reason, now);
            throw new SwapUnavailableException();
        }
    }

    /** O mesmo para a proposta direta (o "Sim" do convite de troca). */
    public void assertRequestStillValid(QueueSwapRequest swap, OffsetDateTime now) {
        if (swap.getStatus() != SwapRequestStatus.PENDING) {
            throw new SwapUnavailableException();
        }
        Reason reason = requestCloseReason(swap);
        if (reason != null) {
            closeRequest(swap, reason, now);
            throw new SwapUnavailableException();
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Regras
    // ─────────────────────────────────────────────────────────────

    /** Por que a oferta nao vale mais (sem olhar a fila fechada, que vem do evento ou da varredura); nulo = vale. */
    Reason offerCloseReason(SwapOffer offer, OffsetDateTime now) {
        if (offer.isFromQueue()) {
            Attendance attendance = offer.getRequesterAttendance();
            return attendance == null || !WAITING.contains(attendance.getStatus()) ? Reason.LEFT_QUEUE : null;
        }
        if (offer.getRequesterClient() != null && offer.getProfessional() != null
                && attendanceRepository.existsByClient_IdAndProfessional_IdAndStatusIn(
                        offer.getRequesterClient().getId(), offer.getProfessional().getId(), WAITING)) {
            return Reason.JOINED_QUEUE;
        }
        if (offer.getCreatedAt() != null && !now.isBefore(offer.getCreatedAt().plus(OUTSIDE_QUEUE_TTL))) {
            return Reason.TIMEOUT;
        }
        return null;
    }

    /** A proposta direta so vale com os dois ainda esperando (SCHEDULED). */
    Reason requestCloseReason(QueueSwapRequest swap) {
        boolean bothWaiting = swap.getProposer().getStatus() == AttendanceStatus.SCHEDULED
                && swap.getTarget().getStatus() == AttendanceStatus.SCHEDULED;
        return bothWaiting ? null : Reason.LEFT_QUEUE;
    }

    /** Fila fechada: a loja nao esta aberta, ou o profissional fechou a fila ou foi para Fora. */
    static boolean queueClosed(Professional professional, Establishment establishment) {
        if (establishment != null && establishment.getOpenStatus() != null
                && establishment.getOpenStatus() != OpenStatus.OPEN) {
            return true;
        }
        return professional != null
                && (Boolean.FALSE.equals(professional.getAcceptingNew())
                    || professional.getWorkStatus() == ProfessionalStatus.OFF);
    }

    // ─────────────────────────────────────────────────────────────
    // Encerrar e avisar
    // ─────────────────────────────────────────────────────────────

    void closeOffer(SwapOffer offer, Reason reason, OffsetDateTime now) {
        offer.setStatus(reason == Reason.CANCELLED ? SwapOfferStatus.CANCELLED : SwapOfferStatus.EXPIRED);
        offer.setRespondedAt(now);
        swapOfferRepository.save(offer);
        log.info("[SwapLifecycle] oferta {} encerrada ({})", offer.getId(), reason);
        announceOfferClosed(offer, Set.of());
    }

    void closeRequest(QueueSwapRequest swap, Reason reason, OffsetDateTime now) {
        swap.setStatus(SwapRequestStatus.CANCELLED);
        swap.setRespondedAt(now);
        swapRequestRepository.save(swap);
        log.info("[SwapLifecycle] proposta {} encerrada ({})", swap.getId(), reason);
        announceRequestClosed(swap);
    }

    /**
     * Avisa pelo WebSocket quem via a oferta: o solicitante e quem esta esperando na fila daquele
     * profissional (a lista de pedidos de cada um), menos {@code skip} (no aceite, os dois lados, que ja
     * recebem o SWAP_OFFER_ACCEPTED).
     */
    public void announceOfferClosed(SwapOffer offer, Set<UUID> skip) {
        if (offer.getEstablishment() == null || offer.getProfessional() == null) {
            return;
        }
        UUID establishmentId = offer.getEstablishment().getId();
        Set<UUID> clients = new LinkedHashSet<>();
        if (offer.getRequesterClient() != null) {
            clients.add(offer.getRequesterClient().getId());
        }
        attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(offer.getProfessional().getId(), establishmentId)
                .stream()
                .map(Attendance::getClient)
                .filter(Objects::nonNull)
                .forEach(c -> clients.add(c.getId()));
        clients.removeAll(skip);
        for (UUID clientId : clients) {
            publisher.notifyClient(clientId, QueueNotification.of("SWAP_OFFER_CLOSED", null, establishmentId,
                    SwapUnavailableException.MESSAGE).withSwapId(offer.getId()));
        }
    }

    /** Avisa os dois lados da proposta direta que ela foi encerrada. */
    public void announceRequestClosed(QueueSwapRequest swap) {
        UUID establishmentId = swap.getProposer().getEstablishment() != null
                ? swap.getProposer().getEstablishment().getId() : null;
        for (Attendance side : List.of(swap.getProposer(), swap.getTarget())) {
            if (side.getClient() != null) {
                publisher.notifyClient(side.getClient().getId(), QueueNotification.of("SWAP_REQUEST_CLOSED",
                        side.getId(), establishmentId, SwapUnavailableException.MESSAGE).withSwapId(swap.getId()));
            }
        }
    }
}
