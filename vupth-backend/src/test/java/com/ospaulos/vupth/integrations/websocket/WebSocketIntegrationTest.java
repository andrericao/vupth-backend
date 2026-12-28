package com.ospaulos.vupth.integrations.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceGuestRequest;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.notification.service.QueuePushService;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests — WebSocket (STOMP).
 *
 * Cobre:
 *  - Broadcast da fila ao vivo: subscriber anonimo em /topic/establishment/{id}/queue
 *    recebe o snapshot quando broadcastQueue e disparado.
 *  - Notificacao pessoal: subscriber autenticado (token no CONNECT) em
 *    /user/queue/notifications recebe a mensagem direcionada ao seu userId.
 *  - Heartbeat: o CONNECTED anuncia heart-beat != 0,0 (regressao do socket zumbi).
 */
@Slf4j
@SpringBootTest(
        classes = VupthApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WebSocketIntegrationTest {

    @LocalServerPort int port;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired QueueWebSocketPublisher queuePublisher;
    @SpyBean QueuePushService queuePushService;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    private WebSocketStompClient newStompClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());
        return client;
    }

    /** Captura o primeiro frame recebido como Map. */
    private static class CapturingHandler implements StompFrameHandler {
        final CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();

        @Override
        public Type getPayloadType(StompHeaders headers) {
            return Map.class;
        }

        @Override
        @SuppressWarnings("unchecked")
        public void handleFrame(StompHeaders headers, Object payload) {
            future.complete((Map<String, Object>) payload);
        }
    }

    @Test
    void broadcastQueue_reachesAnonymousSubscriber() throws Exception {
        // setup: cria um establishment real (broadcastQueue reconstroi o snapshot dele)
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, user.token());
        UUID establishmentId = UUID.fromString(estab.id());
        log.info("[WS-IT] broadcast — establishment={}", establishmentId);

        StompSession session = newStompClient()
                .connectAsync("ws://localhost:" + port + "/ws", new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS);

        CapturingHandler handler = new CapturingHandler();
        session.subscribe("/topic/establishment/" + establishmentId + "/queue", handler);
        Thread.sleep(300); // garante a subscription registrada no broker

        queuePublisher.broadcastQueue(establishmentId);

        Map<String, Object> payload = handler.future.get(5, TimeUnit.SECONDS);
        assertThat(payload).isNotNull();
        assertThat(payload.get("id")).isEqualTo(establishmentId.toString());
        assertThat(payload).containsKey("professionals");

        session.disconnect();
    }

    @Test
    void guestAddedByTheProfessional_reachesTheLiveQueue() throws Exception {
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        String item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        for (int i = 0; i < 2; i++) { // dois clientes ja na fila, antes do convidado
            var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
            mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON).header("Authorization", client.token())
                            .content(mapper.writeValueAsString(Map.of("professionalId", pro.id(), "establishmentId", establishmentId,
                                    "serviceItemIds", List.of(item), "scheduledTime", OffsetDateTime.now().toString()))))
                    .andExpect(status().isCreated());
        }
        String ahead = "SELECT id, status, scheduled_time, promised_time FROM attendance WHERE professional_id = ? AND client_id IS NOT NULL"
                + " ORDER BY scheduled_time";
        List<Map<String, Object>> before = jdbc.queryForList(ahead, UUID.fromString(pro.id()));
        assertThat(before).hasSize(2);
        clearInvocations(queuePushService);

        StompSession session = newStompClient()
                .connectAsync("ws://localhost:" + port + "/ws", new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS);
        // quem assina recebe na hora a fila como esta (vazia): o que vale e o aviso que ja traz o cliente
        CompletableFuture<Void> seen = new CompletableFuture<>();
        session.subscribe("/topic/establishment/" + establishmentId + "/queue", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                if (String.valueOf(payload).contains("Convidado Ao Vivo")) {
                    seen.complete(null);
                }
            }
        });
        Thread.sleep(300); // garante a subscription registrada no broker

        mvc.perform(post("/professional-queue/add-quest-attendance").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", pro.token())
                        .content(mapper.writeValueAsString(new AttendanceGuestRequest(UUID.fromString(establishmentId),
                                UUID.fromString(pro.id()), null, "Convidado Ao Vivo"))))
                .andExpect(status().isCreated());

        seen.get(5, TimeUnit.SECONDS);
        verify(queuePushService, never()).notifyNextInLine(UUID.fromString(establishmentId)); // DEC-597: so a tela muda
        // quem entrou antes segue com a mesma ordem e o mesmo horario; o convidado fica atras dos dois
        assertThat(jdbc.queryForList(ahead, UUID.fromString(pro.id()))).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attendance g WHERE g.professional_id = ? AND g.client_id IS NULL"
                + " AND g.scheduled_time > ALL (SELECT c.scheduled_time FROM attendance c WHERE c.professional_id = g.professional_id"
                + " AND c.client_id IS NOT NULL)", Integer.class, UUID.fromString(pro.id()))).isEqualTo(1);
        session.disconnect();
    }

    @Test
    void personalNotification_reachesAuthenticatedUser() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        UUID userId = UUID.fromString(user.id());
        log.info("[WS-IT] personal — userId={}", userId);

        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", user.token()); // já vem com "Bearer "

        StompSession session = newStompClient()
                .connectAsync("ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(), connectHeaders,
                        new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS);

        CapturingHandler handler = new CapturingHandler();
        session.subscribe("/user/queue/notifications", handler);
        Thread.sleep(300);

        queuePublisher.notifyClient(userId, QueueNotification.of(
                "ATTENDANCE_STARTED", UUID.randomUUID(), UUID.randomUUID(), "É a sua vez!"));

        Map<String, Object> payload = handler.future.get(5, TimeUnit.SECONDS);
        assertThat(payload).isNotNull();
        assertThat(payload.get("type")).isEqualTo("ATTENDANCE_STARTED");
        assertThat(payload.get("message")).isEqualTo("É a sua vez!");

        session.disconnect();
    }

    /**
     * Regressao do socket zumbi: ate 2026-08-01 o servidor respondia {@code heart-beat:0,0} no CONNECTED
     * (broker sem TaskScheduler), entao a queda do socket ocioso no Render passava despercebida — o app
     * seguia "conectado" e nunca reconectava. O cliente so negocia heartbeat se ELE tambem pedir, por isso
     * o teste liga o scheduler do StompClient antes de conectar.
     */
    @Test
    void connect_negotiatesHeartbeat() throws Exception {
        ThreadPoolTaskScheduler clientScheduler = new ThreadPoolTaskScheduler();
        clientScheduler.setThreadNamePrefix("ws-it-client-");
        clientScheduler.setDaemon(true);
        clientScheduler.initialize();

        WebSocketStompClient client = newStompClient();
        client.setTaskScheduler(clientScheduler);
        client.setDefaultHeartbeat(new long[]{10_000, 10_000});

        CompletableFuture<StompHeaders> connected = new CompletableFuture<>();
        StompSession session = null;
        try {
            session = client.connectAsync("ws://localhost:" + port + "/ws",
                    new StompSessionHandlerAdapter() {
                        @Override
                        public void afterConnected(StompSession session, StompHeaders connectedHeaders) {
                            connected.complete(connectedHeaders);
                        }
                    }).get(5, TimeUnit.SECONDS);

            long[] heartbeat = connected.get(5, TimeUnit.SECONDS).getHeartbeat();
            log.info("[WS-IT] heartbeat anunciado pelo servidor: {},{}", heartbeat[0], heartbeat[1]);
            assertThat(heartbeat[0]).as("servidor escreve heartbeat").isEqualTo(10_000);
            assertThat(heartbeat[1]).as("servidor espera heartbeat do cliente").isEqualTo(10_000);
        } finally {
            if (session != null) {
                session.disconnect();
            }
            clientScheduler.shutdown();
        }
    }
}
