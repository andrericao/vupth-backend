package com.ospaulos.vupth.infrastructure.websocket;

import com.ospaulos.vupth.api.establishment.usecase.GetEstablishmentWithQueueUseCase;
import com.ospaulos.vupth.domain.notification.service.QueuePushService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.util.UUID;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** fila-desatualizada-no-aceite: a fila so sai pelo tempo real depois de gravada. */
@ExtendWith(MockitoExtension.class)
class QueueWebSocketPublisherTest {

    @Mock SimpMessagingTemplate messagingTemplate;
    @Mock GetEstablishmentWithQueueUseCase getWithQueueUseCase;
    @Mock QueuePushService queuePushService;
    @InjectMocks QueueWebSocketPublisher publisher;

    private final UUID store = UUID.randomUUID();

    @AfterEach
    void closeTransaction() {
        TransactionSynchronizationManager.clear();
    }

    private void openTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    @Test
    @DisplayName("sem transacao: sai na hora")
    void withoutTransactionSendsNow() {
        publisher.broadcastQueue(store);

        verify(getWithQueueUseCase).execute(store);
        verify(queuePushService).notifyNextInLine(store);
    }

    @Test
    @DisplayName("dentro da transacao: nada sai antes do commit; depois dele, sai uma vez")
    void insideTransactionWaitsForTheCommit() {
        openTransaction();
        publisher.broadcastQueue(store);
        verifyNoInteractions(getWithQueueUseCase, queuePushService, messagingTemplate);

        TransactionSynchronizationUtils.triggerAfterCommit();
        verify(getWithQueueUseCase).execute(store);
        verify(queuePushService).notifyNextInLine(store);
    }

    @Test
    @DisplayName("cliente sem app: so a tela, depois do commit, sem avaliar o push (DEC-597)")
    void refreshScreensNeverPushes() {
        openTransaction();
        publisher.refreshScreens(store);
        verifyNoInteractions(getWithQueueUseCase);

        TransactionSynchronizationUtils.triggerAfterCommit();
        verify(getWithQueueUseCase).execute(store);
        verifyNoInteractions(queuePushService);

        publisher.refreshScreens(null);
        verifyNoInteractions(queuePushService);
    }

    @Test
    @DisplayName("transacao desfeita: ninguem e avisado")
    void rollbackSendsNothing() {
        openTransaction();
        publisher.broadcastQueue(store);

        TransactionSynchronizationUtils.triggerAfterCompletion(
                org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
        verifyNoInteractions(getWithQueueUseCase, queuePushService, messagingTemplate);
    }

    @Test
    @DisplayName("falha no envio depois do commit nao chega a quem aceitou")
    void failureAfterCommitIsSwallowed() {
        when(getWithQueueUseCase.execute(store)).thenThrow(new IllegalStateException("banco fora"));
        doThrow(new IllegalStateException("push fora")).when(queuePushService).notifyNextInLine(store);
        openTransaction();
        publisher.broadcastQueue(store);

        TransactionSynchronizationUtils.triggerAfterCommit(); // nao lanca
        verify(queuePushService).notifyNextInLine(store);
    }
}
