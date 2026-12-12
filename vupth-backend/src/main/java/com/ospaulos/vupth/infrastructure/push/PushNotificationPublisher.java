package com.ospaulos.vupth.infrastructure.push;

import com.ospaulos.vupth.domain.notification.model.DeviceToken;
import com.ospaulos.vupth.domain.notification.model.PendingPushReceipt;
import com.ospaulos.vupth.domain.notification.repository.DeviceTokenRepository;
import com.ospaulos.vupth.domain.notification.repository.PendingPushReceiptRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Envia uma notificacao push para todos os devices de um usuario (backlog #1).
 *
 * <p>Espelha o padrao do {@code QueueWebSocketPublisher}: resolve os tokens do destino e delega ao
 * {@link PushSender}. Best-effort — sem tokens = no-op silencioso; qualquer falha e logada e nunca
 * quebra a operacao chamadora.</p>
 *
 * <p><b>Backlog #28 — a limpeza de token morto mora aqui.</b> Este e o unico ponto que ja conhece a
 * base de devices, entao a politica de ciclo de vida do token fica com ele e o {@link PushSender}
 * segue sendo transporte puro. Ticket com {@code DeviceNotRegistered} = a Expo afirma que aquele
 * aparelho nao recebe mais push (app desinstalado ou token rotacionado): o registro sai da base.
 * Antes disso, o unico caminho de saida era o logout explicito ({@code DELETE /devices}) — quem
 * desinstalasse o app deixaria o token para tras <b>para sempre</b>, e todo push seguinte seria
 * gasto no vazio.</p>
 *
 * <p>Apagar e seguro porque o registro se refaz sozinho: {@code POST /devices} e um upsert por
 * token, entao reinstalar o app recria a linha no proximo login.</p>
 *
 * <p><b>recibos-da-expo:</b> cada ticket aceito com id vira uma linha de {@link PendingPushReceipt};
 * o {@link PushReceiptChecker} le o recibo depois.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushNotificationPublisher {

    private final DeviceTokenRepository deviceTokenRepository;
    private final PushSender pushSender;
    private final PendingPushReceiptRepository pendingReceiptRepository;

    /**
     * modal-antes-de-push (DEC-305): o app aberto que ja mostra o aviso como modal assina este destino pessoal. Enquanto houver a
     * assinatura, o aviso vai por ela e nao gasta push. O app antigo nao assina e segue recebendo o push como sempre.
     */
    public static final String ALERTS_DESTINATION = "/user/queue/alerts";

    /** Opcionais so para os testes unitarios, que montam o publisher na mao. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.messaging.simp.user.SimpUserRegistry userRegistry;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.messaging.simp.SimpMessagingTemplate messagingTemplate;

    /** O corpo do aviso no WS: o mesmo titulo, texto e data do push, e o id que o app devolve no recibo. */
    public record AppAlert(UUID id, String title, String body, Map<String, Object> data) {
    }

    /**
     * Sem o recibo do app ({@code /app/alerts/ack}) neste prazo, o aviso sai por push: cobre a conexao que caiu sem desconectar
     * (o servidor ainda ve a sessao ate o heartbeat vencer).
     */
    private long ackTimeoutMs = 10_000;

    private final Map<UUID, AlertFallback> awaitingAck = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ScheduledExecutorService fallback =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "alert-fallback");
                t.setDaemon(true); // nunca segura o fim da JVM (ver IntentionPromotionScheduler)
                return t;
            });

    @jakarta.annotation.PreDestroy
    void shutdownFallback() {
        fallback.shutdownNow();
    }

    /** O app mostrou o modal: o push de reserva nao sai. Recibo de outro usuario ou repetido e ignorado. */
    public void acknowledge(UUID userId, UUID alertId) {
        if (alertId == null) {
            return;
        }
        AlertFallback pending = awaitingAck.get(alertId);
        if (pending != null && pending.userId().equals(userId) && awaitingAck.remove(alertId, pending)) {
            pending.future().cancel(false);
        }
    }

    private record AlertFallback(UUID userId, java.util.concurrent.ScheduledFuture<?> future) {
    }

    /**
     * Notifica todos os devices do usuario. Devolve se o envio saiu: {@code false} sem usuario, sem aparelho registrado ou se o envio
     * falhou. Quem marca "ja avisado" (ex.: o "e quase a sua vez") so deve marcar com {@code true}; senao o aviso se perde para sempre
     * quando o token do aparelho chega depois da vez. Quem ignora o retorno segue como antes.
     */
    public boolean notifyUser(UUID userId, String title, String body, Map<String, Object> data) {
        if (userId == null) {
            return false;
        }
        if (sendAsModal(userId, title, body, data)) {
            return true;
        }
        return sendPush(userId, title, body, data);
    }

    private boolean sendPush(UUID userId, String title, String body, Map<String, Object> data) {
        try {
            List<String> tokens = deviceTokenRepository.findByUserId(userId).stream()
                    .map(DeviceToken::getToken)
                    .toList();
            if (tokens.isEmpty()) {
                // S43 (push-conta-errada): sem esta linha, "nao chegou" e "nao havia aparelho" ficavam
                // iguais no log — o e-mail saia e o push sumia em silencio.
                log.info("[PUSH] notifyUser user={} title='{}' devices=0 — nenhum aparelho registrado", userId, title);
                return false;
            }
            List<PushTicket> tickets = pushSender.send(tokens, title, body, data);
            log.info("[PUSH] notifyUser user={} title='{}' devices={}", userId, title, tokens.size());
            logTickets(userId, data, tickets);
            purgeDeadTokens(userId, tickets);
            awaitReceipts(userId, title, tickets);
            return true;
        } catch (Exception e) {
            log.warn("[PUSH] falha ao notificar usuario {}: {}", userId, e.getMessage());
            return false;
        }
    }

    /** DEC-305: com o app aberto (assinatura de {@link #ALERTS_DESTINATION}), o aviso vai como modal pelo WS e o push nao sai. */
    private boolean sendAsModal(UUID userId, String title, String body, Map<String, Object> data) {
        if (userRegistry == null || messagingTemplate == null) {
            return false;
        }
        try {
            var user = userRegistry.getUser(userId.toString());
            boolean open = user != null && user.getSessions().stream()
                    .flatMap(session -> session.getSubscriptions().stream())
                    .anyMatch(sub -> ALERTS_DESTINATION.equals(sub.getDestination()));
            if (!open) {
                return false;
            }
            UUID alertId = UUID.randomUUID();
            var future = fallback.schedule(() -> {
                if (awaitingAck.remove(alertId) != null) {
                    log.info("[PUSH] user={} sem recibo do modal em {} ms: vai por push", userId, ackTimeoutMs);
                    sendPush(userId, title, body, data);
                }
            }, ackTimeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            awaitingAck.put(alertId, new AlertFallback(userId, future));
            try {
                messagingTemplate.convertAndSendToUser(userId.toString(), "/queue/alerts", new AppAlert(alertId, title, body, data));
            } catch (RuntimeException e) {
                awaitingAck.remove(alertId);
                future.cancel(false);
                throw e;
            }
            log.info("[PUSH] user={} title='{}' com o app aberto: modal pelo WS (push so sem recibo)", userId, title);
            return true;
        } catch (Exception e) {
            log.warn("[PUSH] modal pelo WS falhou para {}; segue o push: {}", userId, e.getMessage());
            return false;
        }
    }

    /**
     * push-quase-a-vez-nao-chega (31/10): uma linha por ticket da Expo, com o tipo do push, o fim do token, se a Expo aceitou, o id
     * (o mesmo que o recibo cita depois) e o erro. Com isso o Render responde "saiu e a Expo aceitou?" na hora, sem esperar o recibo
     * (~15 min). Nada de token inteiro nem de texto do push.
     */
    private void logTickets(UUID userId, Map<String, Object> data, List<PushTicket> tickets) {
        if (tickets == null) {
            return;
        }
        Object type = data == null ? null : data.get("type");
        for (PushTicket t : tickets) {
            String token = t.token() == null ? "?" : "***" + t.token().substring(Math.max(0, t.token().length() - 5));
            if (t.ok()) {
                log.info("[PUSH] ticket user={} type={} token={} ok id={}", userId, type, token, t.id());
            } else {
                log.warn("[PUSH] ticket user={} type={} token={} RECUSADO error={} msg={}", userId, type, token, t.error(),
                        t.message() == null ? null : (t.message().length() > 120 ? t.message().substring(0, 120) : t.message()));
            }
        }
    }

    /** Guarda os tickets aceitos para ler o recibo depois. Nao lanca: falhar aqui nao desfaz o envio. */
    private void awaitReceipts(UUID userId, String title, List<PushTicket> tickets) {
        if (tickets == null || tickets.isEmpty()) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        String shortTitle = title == null || title.length() <= 200 ? title : title.substring(0, 200);
        List<PendingPushReceipt> pending = tickets.stream()
                .filter(t -> t.ok() && t.id() != null && !t.id().isBlank())
                .map(t -> new PendingPushReceipt(t.id(), t.token(), userId, shortTitle, now))
                .toList();
        if (pending.isEmpty()) {
            return;
        }
        try {
            pendingReceiptRepository.saveAll(pending);
        } catch (Exception e) {
            log.warn("[PUSH] falha ao guardar {} ticket(s) para o recibo do usuario {}: {}",
                    pending.size(), userId, e.getMessage());
        }
    }

    /**
     * Remove da base os tokens que a Expo declarou mortos. Nao lanca: a limpeza e manutencao, e
     * falhar nela nao pode transformar um push entregue em erro para o chamador.
     */
    private void purgeDeadTokens(UUID userId, List<PushTicket> tickets) {
        if (tickets == null || tickets.isEmpty()) {
            return;
        }
        for (PushTicket ticket : tickets) {
            if (!ticket.isDeviceGone()) {
                continue;
            }
            try {
                deviceTokenRepository.deleteByToken(ticket.token());
                log.info("[PUSH] device token removido (DeviceNotRegistered) — user={} token={}",
                        userId, PushTokenMask.mask(ticket.token()));
            } catch (Exception e) {
                log.warn("[PUSH] falha ao remover device token morto {} do usuario {}: {}",
                        PushTokenMask.mask(ticket.token()), userId, e.getMessage());
            }
        }
    }
}
