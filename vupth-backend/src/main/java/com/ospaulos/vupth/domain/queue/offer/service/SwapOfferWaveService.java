package com.ospaulos.vupth.domain.queue.offer.service;

import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferNoticeRepository;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * pedido-unico-de-troca (DEC-294, item 4; DEC-193): o push do pedido de troca sai em ondas, nao de uma vez.
 * <ul>
 *   <li>O WebSocket ja avisou todos na hora (quem esta com o app aberto ve a tela); o push vem depois.</li>
 *   <li>Ordem: o vizinho (indice ±1 de quem pediu) primeiro, os demais sorteados; ondas de {@link #WAVE_SIZE} clientes,
 *       uma a cada 5 a 10 s.</li>
 *   <li>Quem ja viu ({@code seen}) ou recusou fica fora; as ondas param quando o pedido deixa de estar aberto.</li>
 * </ul>
 * Timer proprio (como o jitter da vaga), armado so depois do commit; {@code vupth.swap-waves.auto-arm=false} nos testes,
 * que chamam {@link #fireWave} direto.
 */
@Slf4j
@Service
public class SwapOfferWaveService {

    public static final int WAVE_SIZE = 5;

    private final SwapOfferNoticeRepository notices;
    private final SwapOfferRepository offers;
    private final PushNotificationPublisher pushPublisher;
    private final TransactionTemplate tx;
    private final boolean autoArm;
    private final long minGapMs;
    private final long maxGapMs;

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "swap-offer-waves");
        t.setDaemon(true);
        return t;
    });

    public SwapOfferWaveService(SwapOfferNoticeRepository notices, SwapOfferRepository offers,
                                PushNotificationPublisher pushPublisher, TransactionTemplate tx,
                                @Value("${vupth.swap-waves.auto-arm:true}") boolean autoArm,
                                @Value("${vupth.swap-waves.min-gap-ms:5000}") long minGapMs,
                                @Value("${vupth.swap-waves.max-gap-ms:10000}") long maxGapMs) {
        this.notices = notices;
        this.offers = offers;
        this.pushPublisher = pushPublisher;
        this.tx = tx;
        this.autoArm = autoArm;
        this.minGapMs = minGapMs;
        this.maxGapMs = Math.max(minGapMs, maxGapMs);
    }

    /** Quem recebe o pedido: o cliente e o atendimento dele na fila. */
    public record Recipient(UUID clientId, UUID attendanceId, boolean neighbor) {
    }

    /**
     * Grava a quem o pedido vai e em qual onda, e arma as ondas depois do commit. Devolve o numero de ondas.
     * {@code message} e o texto do push (o mesmo do WebSocket).
     */
    @Transactional
    public int plan(UUID offerId, List<Recipient> recipients, String message) {
        List<Recipient> order = order(recipients);
        OffsetDateTime now = OffsetDateTime.now();
        List<SwapOfferNotice> rows = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            Recipient r = order.get(i);
            SwapOfferNotice n = notices.findBySwapOfferIdAndClientId(offerId, r.clientId())
                    .orElseGet(() -> new SwapOfferNotice(offerId, r.clientId(), r.attendanceId(), now));
            n.setWave(i / WAVE_SIZE);
            rows.add(n);
        }
        notices.saveAll(rows);
        int waves = order.isEmpty() ? 0 : (order.size() - 1) / WAVE_SIZE + 1;
        if (autoArm && waves > 0) {
            afterCommit(() -> arm(offerId, waves, message));
        }
        return waves;
    }

    /** O vizinho primeiro; os demais em ordem sorteada. */
    static List<Recipient> order(List<Recipient> recipients) {
        List<Recipient> neighbors = new ArrayList<>();
        List<Recipient> others = new ArrayList<>();
        for (Recipient r : recipients) {
            (r.neighbor() ? neighbors : others).add(r);
        }
        Collections.shuffle(others, ThreadLocalRandom.current());
        neighbors.addAll(others);
        return neighbors;
    }

    private void arm(UUID offerId, int waves, String message) {
        long at = 0;
        for (int wave = 0; wave < waves; wave++) {
            at += minGapMs + (maxGapMs > minGapMs ? ThreadLocalRandom.current().nextLong(maxGapMs - minGapMs + 1) : 0);
            final int w = wave;
            timer.schedule(() -> {
                try {
                    tx.executeWithoutResult(s -> fireWave(offerId, w, message));
                } catch (RuntimeException e) {
                    log.warn("[SwapWaves] onda {} do pedido {} falhou: {}", w, offerId, e.getMessage());
                }
            }, at, TimeUnit.MILLISECONDS);
        }
    }

    /** Uma onda: push a quem dela ainda nao viu, nao recusou e nao recebeu. Devolve quantos receberam. */
    @Transactional
    public int fireWave(UUID offerId, int wave, String message) {
        boolean open = offers.findById(offerId).map(o -> o.getStatus() == SwapOfferStatus.OPEN).orElse(false);
        if (!open) {
            return 0;
        }
        OffsetDateTime now = OffsetDateTime.now();
        int sent = 0;
        for (SwapOfferNotice n : notices.findBySwapOfferIdAndWave(offerId, wave)) {
            if (n.getSeenAt() != null || n.getRefusedAt() != null || n.getPushedAt() != null) {
                continue;
            }
            pushPublisher.notifyUser(n.getClientId(), "Troca de posição", message, Map.of(
                    "type", "SWAP_OFFER_CREATED",
                    "attendanceId", n.getAttendanceId() != null ? n.getAttendanceId().toString() : "",
                    "swapOfferId", offerId.toString(),
                    // DEC-321 (BAK-17): o "Trocar" da notificacao (categoria TROCA) aceita pelo offerId
                    "offerId", offerId.toString()));
            n.setPushedAt(now);
            sent++;
        }
        log.info("[SwapWaves] pedido {} onda {} — {} push(es)", offerId, wave, sent);
        return sent;
    }

    private static void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }
}
