package com.ospaulos.vupth.web.websocket;

import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.UUID;

/** modal-antes-de-push (DEC-305): o app manda {@code /app/alerts/ack} com o {@code id} do aviso assim que mostra o modal. */
@Controller
@RequiredArgsConstructor
public class AlertAckController {

    private final PushNotificationPublisher publisher;

    public record Ack(UUID id) {
    }

    @MessageMapping("/alerts/ack")
    public void ack(@Payload Ack ack, Principal principal) {
        if (principal == null || ack == null) {
            return;
        }
        try {
            publisher.acknowledge(UUID.fromString(principal.getName()), ack.id());
        } catch (IllegalArgumentException ignored) {
            // principal sem userId: nada a fazer
        }
    }
}
