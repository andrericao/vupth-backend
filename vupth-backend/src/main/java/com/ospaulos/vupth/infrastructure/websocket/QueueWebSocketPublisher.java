package com.ospaulos.vupth.infrastructure.websocket;

import com.ospaulos.vupth.api.establishment.usecase.GetEstablishmentWithQueueUseCase;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.notification.service.QueuePushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/**
 * Publica eventos da fila via WebSocket.
 *
 * O snapshot da fila e lido numa transacao propria, entao so sai depois de gravar: chamado de dentro
 * de uma transacao (aceite da solicitacao, trocas), {@link #broadcastQueue} espera o commit.
 *
 * Falhas de envio sao logadas e engolidas — o WebSocket e um canal best-effort
 * e nunca deve quebrar a resposta HTTP da operacao principal.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueueWebSocketPublisher {

    private final SimpMessagingTemplate messagingTemplate;
    private final GetEstablishmentWithQueueUseCase getWithQueueUseCase;
    private final QueuePushService queuePushService;

    /**
     * Broadcast do snapshot atualizado da fila para todos que observam a loja, e — como a fila mudou —
     * dispara o push "voce e o proximo" para quem passou a ser a frente da fila (item de notificacoes,
     * deduplicado pela flag {@code next_notified}). Ambos best-effort: falha nunca quebra a resposta HTTP.
     * Com transacao aberta, sai depois do commit; se ela for desfeita, nao sai.
     */
    public void broadcastQueue(UUID establishmentId) {
        if (establishmentId == null) {
            return;
        }
        afterCommit(() -> {
            sendQueue(establishmentId);
            try {
                queuePushService.notifyNextInLine(establishmentId);
            } catch (Exception e) {
                log.warn("[PUSH] falha ao avaliar next-in-line do establishment {}: {}",
                        establishmentId, e.getMessage());
            }
        });
    }

    /** So atualiza a fila e a espera em quem esta com a tela aberta: nenhum aviso nem push (DEC-597, cliente sem app). */
    public void refreshScreens(UUID establishmentId) {
        if (establishmentId == null) {
            return;
        }
        afterCommit(() -> sendQueue(establishmentId));
    }

    /** Sem transacao aberta, roda na hora. */
    private static void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }

    private void sendQueue(UUID establishmentId) {
        try {
            var snapshot = getWithQueueUseCase.execute(establishmentId);
            messagingTemplate.convertAndSend(
                    "/topic/establishment/" + establishmentId + "/queue", snapshot);
            log.info("[WS] broadcast fila — establishment={}", establishmentId);
        } catch (Exception e) {
            log.warn("[WS] falha ao broadcastar fila do establishment {}: {}",
                    establishmentId, e.getMessage());
        }
    }

    /** Notificacao pessoal direcionada a um cliente especifico (por userId). */
    public void notifyClient(UUID clientId, QueueNotification notification) {
        if (clientId == null || notification == null) {
            return;
        }
        try {
            messagingTemplate.convertAndSendToUser(
                    clientId.toString(), "/queue/notifications", notification);
            log.info("[WS] notificacao pessoal — client={} type={}", clientId, notification.type());
        } catch (Exception e) {
            log.warn("[WS] falha ao notificar cliente {}: {}", clientId, e.getMessage());
        }
    }
}
