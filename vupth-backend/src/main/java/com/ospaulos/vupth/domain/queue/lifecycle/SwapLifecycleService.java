package com.ospaulos.vupth.domain.queue.lifecycle;

import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.service.ClientWaitCalculator;
import com.ospaulos.vupth.domain.shared.BusinessClock;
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

import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * ciclo-do-pedido-de-troca (DEC-282, regra final do André, 01/12): o pedido de troca vive no maximo ate o
 * inicio previsto do servico de quem pediu, e some para todos quando morre.
 *
 * <ul>
 *   <li><b>Prazo:</b> acompanha a previsao de quem pediu ({@link ClientWaitCalculator}); em zero ou menos, morre.
 *       Conferido na varredura (a cada minuto) e no aceite.</li>
 *   <li><b>Antes, se quem pediu:</b> cancela, comeca a ser atendido, sai da fila, e removido, nao comparece ou muda
 *       de vez (adiar, ir para o fim) — os ganchos {@code expire...ForAttendance} dos controllers; a varredura e a rede.</li>
 *   <li><b>Aceito:</b> morre; e se quem aceitou tambem tinha um pedido ativo, o dele morre ({@link #closeOwnRequestsOf}).</li>
 *   <li><b>Mudar o servico nao encerra:</b> quem ve o pedido e recalculado pela duracao (ate 10 min, D14) ao listar e no aceite.</li>
 *   <li><b>So o atendimento de quem pediu e acompanhado.</b> Fechar a loja ou a fila nao encerra pedido.</li>
 *   <li><b>De fora da fila (DEC-289):</b> morre na espera escolhida (30, 60 ou 120 min), no fechamento do dia (a
 *       virada no fuso da loja), se for aceito, cancelado ou se a pessoa entrar na fila.</li>
 * </ul>
 * Cada encerramento manda {@code SWAP_OFFER_CLOSED} / {@code SWAP_REQUEST_CLOSED} (com {@code swapId}) pelo
 * WebSocket a quem via o pedido, para a tela tira-lo; sem push.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class SwapLifecycleService {

    static final List<AttendanceStatus> WAITING = List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.LATE);

    public enum Reason { ACCEPTED, CANCELLED, LEFT_QUEUE, JOINED_QUEUE, TIME_UP, DAY_CLOSED, ACCEPTOR_SWAPPED }

    private final SwapOfferRepository swapOfferRepository;
    private final QueueSwapRequestRepository swapRequestRepository;
    private final AttendanceRepository attendanceRepository;
    private final QueueWebSocketPublisher publisher;
    private final ClientWaitCalculator clientWaitCalculator;

    // ─────────────────────────────────────────────────────────────
    // Varredura (o agendador chama a cada minuto)
    // ─────────────────────────────────────────────────────────────

    /** Encerra todo pedido aberto que deixou de valer. Devolve quantos encerrou. */
    public int sweep(OffsetDateTime now) {
        int closed = 0;
        for (SwapOffer offer : swapOfferRepository.findAllByStatusEager(SwapOfferStatus.OPEN)) {
            Reason reason = offerCloseReason(offer, now);
            if (reason != null) {
                closeOffer(offer, reason, now);
                closed++;
            }
        }
        for (QueueSwapRequest swap : swapRequestRepository.findAllByStatusEager(SwapRequestStatus.PENDING)) {
            Reason reason = requestCloseReason(swap, now);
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

    /**
     * Quem aceitou uma troca e tinha o proprio pedido ativo (oferta ou proposta feita por esse atendimento): o dele
     * morre, porque a vez dele mudou.
     */
    public void closeOwnRequestsOf(UUID attendanceId, UUID exceptSwapId) {
        if (attendanceId == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        swapOfferRepository.findByRequesterAttendanceAndStatus(attendanceId, SwapOfferStatus.OPEN).stream()
                .filter(o -> !o.getId().equals(exceptSwapId))
                .forEach(o -> closeOffer(o, Reason.ACCEPTOR_SWAPPED, now));
        swapRequestRepository.findByStatusInvolvingAttendance(attendanceId, SwapRequestStatus.PENDING).stream()
                .filter(s -> !s.getId().equals(exceptSwapId))
                .filter(s -> attendanceId.equals(s.getProposer().getId()))
                .forEach(s -> closeRequest(s, Reason.ACCEPTOR_SWAPPED, now));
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
        Reason reason = requestCloseReason(swap, now);
        if (reason != null) {
            closeRequest(swap, reason, now);
            throw new SwapUnavailableException();
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Regras (so o atendimento de quem pediu)
    // ─────────────────────────────────────────────────────────────

    /** Por que a oferta nao vale mais; nulo = vale. */
    Reason offerCloseReason(SwapOffer offer, OffsetDateTime now) {
        if (offer.isFromQueue()) {
            return requesterCloseReason(offer.getRequesterAttendance(), now);
        }
        if (offer.getRequesterClient() != null && offer.getProfessional() != null
                && attendanceRepository.existsByClient_IdAndProfessional_IdAndStatusIn(
                        offer.getRequesterClient().getId(), offer.getProfessional().getId(), WAITING)) {
            return Reason.JOINED_QUEUE;
        }
        // DEC-289: a espera que quem pediu escolheu (30, 60 ou 120 min)
        if (offer.getExpiresAt() != null && !now.isBefore(offer.getExpiresAt())) {
            return Reason.TIME_UP;
        }
        if (offer.getCreatedAt() != null && dayClosed(offer.getCreatedAt(), now)) {
            return Reason.DAY_CLOSED;
        }
        return null;
    }

    /** A proposta direta acompanha so quem pediu (o proposer). */
    Reason requestCloseReason(QueueSwapRequest swap, OffsetDateTime now) {
        return requesterCloseReason(swap.getProposer(), now);
    }

    /** Quem pediu deixou de esperar, ou a previsao do inicio do servico dele chegou a zero. */
    Reason requesterCloseReason(Attendance requester, OffsetDateTime now) {
        if (requester == null || !WAITING.contains(requester.getStatus())) {
            return Reason.LEFT_QUEUE;
        }
        OptionalInt wait = clientWaitCalculator.clientWaitMinutes(requester, now);
        return wait.isPresent() && wait.getAsInt() <= 0 ? Reason.TIME_UP : null;
    }

    /** O pedido de fora da fila morre no fechamento do dia: a data dele, no fuso da loja, ja passou. */
    static boolean dayClosed(OffsetDateTime createdAt, OffsetDateTime now) {
        return BusinessClock.dateAt(createdAt).isBefore(BusinessClock.dateAt(now));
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
