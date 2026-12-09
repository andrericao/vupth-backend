package com.ospaulos.vupth.unit.push;

import com.ospaulos.vupth.domain.notification.model.DeviceToken;
import com.ospaulos.vupth.domain.notification.repository.DeviceTokenRepository;
import com.ospaulos.vupth.domain.notification.repository.PendingPushReceiptRepository;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.push.PushSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** modal-antes-de-push (DEC-305): app aberto e assinando os avisos = modal pelo WS, sem push; o resto segue no push. */
class ModalBeforePushTest {

    private final UUID userId = UUID.randomUUID();
    private DeviceTokenRepository tokens;
    private PushSender sender;
    private SimpUserRegistry registry;
    private SimpMessagingTemplate template;
    private PushNotificationPublisher publisher;

    @BeforeEach
    void setUp() {
        tokens = mock(DeviceTokenRepository.class);
        sender = mock(PushSender.class);
        registry = mock(SimpUserRegistry.class);
        template = mock(SimpMessagingTemplate.class);
        publisher = new PushNotificationPublisher(tokens, sender, mock(PendingPushReceiptRepository.class));
        ReflectionTestUtils.setField(publisher, "userRegistry", registry);
        ReflectionTestUtils.setField(publisher, "messagingTemplate", template);
        when(tokens.findByUserId(userId)).thenReturn(List.of(new DeviceToken(userId, "ExponentPushToken[abc]", "android")));
        when(sender.send(anyList(), anyString(), anyString(), anyMap())).thenReturn(List.of());
    }

    private void connected(String... destinations) {
        SimpUser user = mock(SimpUser.class);
        SimpSession session = mock(SimpSession.class);
        Set<SimpSubscription> subs = new java.util.HashSet<>();
        for (String d : destinations) {
            SimpSubscription sub = mock(SimpSubscription.class);
            when(sub.getDestination()).thenReturn(d);
            subs.add(sub);
        }
        when(session.getSubscriptions()).thenReturn(subs);
        when(user.getSessions()).thenReturn(Set.of(session));
        when(registry.getUser(userId.toString())).thenReturn(user);
    }

    @Test
    @DisplayName("app aberto assinando /user/queue/alerts: modal pelo WS e nenhum push")
    void openAppGetsModal() {
        connected("/user/queue/notifications", PushNotificationPublisher.ALERTS_DESTINATION);
        assertTrue(publisher.notifyUser(userId, "Sua vez", "Venha", Map.of("type", "QUEUE")));
        verify(template).convertAndSendToUser(eq(userId.toString()), eq("/queue/alerts"),
                eq(new PushNotificationPublisher.AppAlert("Sua vez", "Venha", Map.of("type", "QUEUE"))));
        verifyNoInteractions(sender);
    }

    @Test
    @DisplayName("app antigo (sem a assinatura dos avisos) segue recebendo push")
    void oldAppGetsPush() {
        connected("/user/queue/notifications");
        publisher.notifyUser(userId, "Sua vez", "Venha", Map.of("type", "QUEUE"));
        verify(sender).send(anyList(), eq("Sua vez"), eq("Venha"), anyMap());
        verify(template, never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("app fechado: push")
    void closedAppGetsPush() {
        publisher.notifyUser(userId, "Sua vez", "Venha", Map.of("type", "QUEUE"));
        verify(sender).send(anyList(), anyString(), anyString(), anyMap());
    }

    @Test
    @DisplayName("WS falhou: cai no push")
    void wsFailureFallsBackToPush() {
        connected(PushNotificationPublisher.ALERTS_DESTINATION);
        doThrow(new RuntimeException("caiu")).when(template).convertAndSendToUser(anyString(), anyString(), any());
        publisher.notifyUser(userId, "Sua vez", "Venha", Map.of("type", "QUEUE"));
        verify(sender).send(anyList(), anyString(), anyString(), anyMap());
    }
}
