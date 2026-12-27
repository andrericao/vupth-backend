package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.queue.offer.dto.request.SwapOfferCreateRequest;
import com.ospaulos.vupth.api.queue.swap.dto.request.SwapRequestCreateRequest;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.lifecycle.SwapLifecycleService;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.swap.SwapRequestStatus;
import com.ospaulos.vupth.domain.queue.swap.repository.QueueSwapRequestRepository;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ciclo-do-pedido-de-troca (DEC-282): cada forma de encerrar o pedido de troca. O pedido encerrado sai com
 * SWAP_OFFER_CLOSED / SWAP_REQUEST_CLOSED pelo WebSocket (com o swapId), e aceitar um encerrado da
 * 409 SWAP_UNAVAILABLE "Este pedido não está mais disponível.".
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SwapLifecycleIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired QueueSwapRequestRepository swapRequestRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired UserRepository userRepository;
    @Autowired ServiceItemRepository serviceItemRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired SwapLifecycleService lifecycle;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @MockBean PushNotificationPublisher pushPublisher;
    @MockBean QueueWebSocketPublisher wsPublisher;

    private final Faker faker = new Faker();

    String ownerProfToken, professionalId, establishmentId;
    List<UUID> serviceItemIds;
    String barbaId;

    private record C(String token, String clientId) {}
    private record Q(String id, String token, String clientId) {}

    @BeforeAll
    void setup() throws Exception {
        var ownerProf = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerProfToken = ownerProf.token();
        this.professionalId = ownerProf.id();
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerProfToken);
        this.establishmentId = estab.id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        noonAtTheStore();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerProfToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        var s1 = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        this.serviceItemIds = List.of(UUID.fromString(s1.id()));
        this.barbaId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.BARBA, "Barba", BigDecimal.valueOf(20)).id();
    }

    @BeforeEach
    void reopenAndReset() {
        TestUserUtils.startShift(professionalRepository, establishmentId);
        Mockito.clearInvocations(wsPublisher);
    }

    // ── Helpers ───────────────────────────────────────────────────

    /** Poe a loja num fuso em que agora e meio-dia: "31 min depois" fica no mesmo dia, mesmo com a suite rodando as 23h40. */
    private void noonAtTheStore() {
        int offset = 12 - OffsetDateTime.now(java.time.ZoneOffset.UTC).getHour(); // -11 a +12
        String zone = "Etc/GMT" + (offset > 0 ? "-" : "+") + Math.abs(offset); // em Etc/GMT o sinal e invertido
        assertThat(jdbc.update("UPDATE establishment SET time_zone = ? WHERE id = ?", zone, UUID.fromString(establishmentId)))
                .isEqualTo(1);
    }

    private C client() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        return new C(user.token(), user.id());
    }

    private Q enqueue() throws Exception {
        C c = client();
        AttendanceRequest request = new AttendanceRequest(
                UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(c.clientId()), serviceItemIds, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 30, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", c.token()).content(mapper.writeValueAsString(request)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), c.token(), c.clientId());
    }

    private String offerInQueue(Q q) throws Exception {
        return created(post("/swap-offers"), q.token(),
                new SwapOfferCreateRequest(UUID.fromString(q.id()), null, null, SwapOfferDirection.EARLIER));
    }

    private String offerOutside(C c) throws Exception {
        return created(post("/swap-offers"), c.token(),
                new SwapOfferCreateRequest(null, UUID.fromString(professionalId), serviceItemIds, SwapOfferDirection.EARLIER));
    }

    private String swapRequest(Q proposer, Q target) throws Exception {
        return created(post("/swap-requests"), proposer.token(),
                new SwapRequestCreateRequest(UUID.fromString(proposer.id()), UUID.fromString(target.id())));
    }

    private String created(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
                           String token, Object body) throws Exception {
        MvcResult r = mvc.perform(req.contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                .content(mapper.writeValueAsString(body))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return new JSONObject(r.getResponse().getContentAsString()).getString("id");
    }

    private SwapOfferStatus offerStatus(String id) {
        return swapOfferRepository.findById(UUID.fromString(id)).orElseThrow().getStatus();
    }

    private SwapRequestStatus requestStatus(String id) {
        return swapRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus();
    }

    /** O cliente recebeu pelo WebSocket o aviso de encerramento deste pedido? */
    private boolean closedSentTo(String clientId, String type, String swapId) {
        ArgumentCaptor<QueueNotification> n = ArgumentCaptor.forClass(QueueNotification.class);
        Mockito.verify(wsPublisher, Mockito.atLeast(0)).notifyClient(Mockito.eq(UUID.fromString(clientId)), n.capture());
        return n.getAllValues().stream().anyMatch(x -> type.equals(x.type())
                && UUID.fromString(swapId).equals(x.swapId())
                && "Este pedido não está mais disponível.".equals(x.message()));
    }

    private void assertUnavailable(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        JSONObject body = new JSONObject(r.getResponse().getContentAsString());
        assertThat(body.getString("code")).isEqualTo("SWAP_UNAVAILABLE");
        assertThat(body.getString("message")).isEqualTo("Este pedido não está mais disponível.");
    }

    private MvcResult acceptOffer(String token, String offerId) throws Exception {
        return mvc.perform(patch("/swap-offers/{id}/accept", offerId).header("Authorization", token)).andReturn();
    }

    private MvcResult respond(String token, String swapId, boolean accept) throws Exception {
        return mvc.perform(patch("/swap-requests/{id}", swapId).param("accept", String.valueOf(accept))
                .header("Authorization", token)).andReturn();
    }

    /** Ids das propostas pendentes que o cliente ve em GET /swap-requests/me. */
    private List<String> pendingIdsOf(Q q) throws Exception {
        MvcResult r = mvc.perform(get("/swap-requests/me").header("Authorization", q.token())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        org.json.JSONArray arr = new org.json.JSONArray(r.getResponse().getContentAsString());
        List<String> ids = new java.util.ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            ids.add(arr.getJSONObject(i).getString("id"));
        }
        return ids;
    }

    /** Esvazia a fila deste profissional (espera e em curso), sem ganchos: so para montar o prazo. */
    private void clearQueue() {
        UUID prof = UUID.fromString(professionalId);
        attendanceRepository.findAll().stream()
                .filter(x -> x.getProfessional() != null && prof.equals(x.getProfessional().getId()))
                .filter(x -> List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.LATE,
                        AttendanceStatus.IN_PROGRESS, AttendanceStatus.PAUSED).contains(x.getStatus()))
                .forEach(x -> {
                    x.setStatus(AttendanceStatus.CANCELLED);
                    attendanceRepository.save(x);
                });
    }

    // ── Oferta aberta (/swap-offers) ──────────────────────────────

    @Test @Order(1)
    @DisplayName("aceita: some para quem ainda via (SWAP_OFFER_CLOSED) e o segundo aceite da 409 SWAP_UNAVAILABLE")
    void offerAccepted() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        Q c = enqueue();
        String offer = offerInQueue(c);

        assertThat(acceptOffer(a.token(), offer).getResponse().getStatus()).isEqualTo(200);

        assertThat(closedSentTo(b.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", offer)).as("quem aceitou recebe o ACCEPTED").isFalse();
        assertUnavailable(acceptOffer(b.token(), offer));
    }

    @Test @Order(2)
    @DisplayName("cancelada: CANCELLED, aviso a fila e cancelar de novo da 409 SWAP_UNAVAILABLE")
    void offerCancelled() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        String offer = offerInQueue(b);

        mvc.perform(delete("/swap-offers/{id}", offer).header("Authorization", b.token()))
                .andExpect(status().isNoContent());

        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.CANCELLED);
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertUnavailable(mvc.perform(delete("/swap-offers/{id}", offer).header("Authorization", b.token())).andReturn());
        assertUnavailable(acceptOffer(a.token(), offer));
    }

    @Test @Order(3)
    @DisplayName("quem pediu sai da fila: EXPIRED na hora, com aviso")
    void offerRequesterLeaves() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        String offer = offerInQueue(b);

        mvc.perform(delete("/attendances/{id}/leave-queue", b.id()).header("Authorization", b.token()))
                .andExpect(status().isOk());

        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertUnavailable(acceptOffer(a.token(), offer));
    }

    @Test @Order(4)
    @DisplayName("quem pediu comeca a ser atendido: EXPIRED na hora")
    void offerRequesterStarts() throws Exception {
        // a fila deste profissional so tem quem os testes acima deixaram; o primeiro da fila e atendido
        Q b = enqueue();
        String offer = offerInQueue(b);
        for (var waiting : attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(
                UUID.fromString(professionalId), UUID.fromString(establishmentId))) {
            if (!waiting.getId().toString().equals(b.id())) {
                waiting.setStatus(AttendanceStatus.CANCELLED); // so b fica na fila: ele e o proximo
                attendanceRepository.save(waiting);
            }
        }

        mvc.perform(patch("/attendances/{id}/start", b.id()).header("Authorization", ownerProfToken))
                .andExpect(status().isOk());

        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(closedSentTo(b.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
    }

    @Test @Order(5)
    @DisplayName("de fora da fila: sem prazo de minutos; morre no fechamento do dia (virada no fuso da loja)")
    void offerOutsideDiesAtDayClose() throws Exception {
        Q a = enqueue();
        C r = client();
        String offer = offerOutside(r);

        lifecycle.sweep(OffsetDateTime.now().plusMinutes(31));
        assertThat(offerStatus(offer)).as("os 30 minutos sairam").isEqualTo(SwapOfferStatus.OPEN);

        lifecycle.sweep(OffsetDateTime.now().plusDays(1));
        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertThat(closedSentTo(r.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
    }

    @Test @Order(6)
    @DisplayName("fechar a fila nao encerra pedido (DEC-282 final)")
    void queueClosedKeepsRequests() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        String offer = offerInQueue(b);
        String swap = swapRequest(b, a);

        mvc.perform(patch("/professional/me/accepting-new").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerProfToken).content("{\"value\": false}"))
                .andExpect(status().isOk());
        lifecycle.sweep(OffsetDateTime.now());

        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.OPEN);
        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.PENDING);
    }

    @Test @Order(7)
    @DisplayName("DEC-294: sem prazo — com a previsao em zero (profissional livre) o pedido segue vivo")
    void noTimeUpAtRequesterStart() throws Exception {
        clearQueue();
        Q y = enqueue();
        Q x = enqueue();
        String offer = offerInQueue(x);
        String swap = swapRequest(x, y);

        lifecycle.sweep(OffsetDateTime.now());
        assertThat(offerStatus(offer)).as("y na frente: previsao de 30 min").isEqualTo(SwapOfferStatus.OPEN);
        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.PENDING);

        // y deixa a fila por um caminho sem gancho: a previsao de x chega a zero
        var ahead = attendanceRepository.findById(UUID.fromString(y.id())).orElseThrow();
        ahead.setStatus(AttendanceStatus.CANCELLED);
        attendanceRepository.save(ahead);

        lifecycle.sweep(OffsetDateTime.now());
        assertThat(offerStatus(offer)).as("x e o primeiro, previsao zero: segue vivo").isEqualTo(SwapOfferStatus.OPEN);
        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.PENDING);
    }

    @Test @Order(8)
    @DisplayName("quem pediu muda de vez (ir para o fim): encerra na hora")
    void requesterMovesToEnd() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        Q c = enqueue();
        String offer = offerInQueue(b);
        String swap = swapRequest(b, a);

        mvc.perform(patch("/attendances/{id}/move-to-end", b.id()).header("Authorization", b.token()))
                .andExpect(status().isOk());

        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.CANCELLED);
        assertThat(closedSentTo(c.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertThat(closedSentTo(a.clientId(), "SWAP_REQUEST_CLOSED", swap)).isTrue();
    }

    @Test @Order(9)
    @DisplayName("mudar o servico nao encerra: quem recebe deixa de ver o pedido e o Sim da 422 de duracao")
    void serviceChangeRecomputesWhoSees() throws Exception {
        Q a = enqueue();
        Q b = enqueue(); // o ultimo: so ele pode acrescentar servico
        String swap = swapRequest(b, a);
        assertThat(pendingIdsOf(a)).contains(swap);

        mvc.perform(patch("/attendances/{id}/service-items", b.id()).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", b.token())
                        .content("{\"serviceItemIds\":[\"" + barbaId + "\"]}"))
                .andExpect(status().isOk());

        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.PENDING);
        assertThat(pendingIdsOf(b)).as("quem pediu segue vendo").contains(swap);
        assertThat(pendingIdsOf(a)).as("60 x 30 min: fora dos 10 min").doesNotContain(swap);
        MvcResult r = respond(a.token(), swap, true);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(new JSONObject(r.getResponse().getContentAsString()).getString("code"))
                .isEqualTo("QUEUE_SWAP_DURATION_INCOMPATIBLE");
    }

    // ── Proposta direta (/swap-requests, o convite de troca) ──────

    @Test @Order(10)
    @DisplayName("proposta: quem pediu sai da fila -> CANCELLED, os dois avisados, o Sim da 409 SWAP_UNAVAILABLE")
    void requestProposerLeaves() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        String swap = swapRequest(b, a);

        mvc.perform(delete("/attendances/{id}/leave-queue", b.id()).header("Authorization", b.token()))
                .andExpect(status().isOk());

        assertThat(requestStatus(swap)).isEqualTo(SwapRequestStatus.CANCELLED);
        assertThat(closedSentTo(a.clientId(), "SWAP_REQUEST_CLOSED", swap)).isTrue();
        assertUnavailable(respond(a.token(), swap, true));
    }

    @Test @Order(11)
    @DisplayName("proposta ja recusada: o Sim do aviso antigo da 409 SWAP_UNAVAILABLE")
    void requestAlreadyAnswered() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        String swap = swapRequest(b, a);
        assertThat(respond(a.token(), swap, false).getResponse().getStatus()).isEqualTo(200);

        mvc.perform(patch("/swap-requests/{id}", swap).param("accept", "true").header("Authorization", a.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SWAP_UNAVAILABLE"));
    }

    @Test @Order(12)
    @DisplayName("quem aceita uma proposta e tinha a propria oferta ativa: a dele morre")
    void acceptorOwnOfferDies() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        Q c = enqueue();
        String mine = offerInQueue(b);
        String swap = swapRequest(c, b);

        assertThat(respond(b.token(), swap, true).getResponse().getStatus()).isEqualTo(200);

        assertThat(offerStatus(mine)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", mine)).isTrue();
    }

    @Test @Order(13)
    @DisplayName("quem aceita uma oferta e tinha a propria proposta pendente: a dele morre")
    void acceptorOwnRequestDies() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        Q c = enqueue();
        String mine = swapRequest(b, a);
        String offer = offerInQueue(c);

        assertThat(acceptOffer(b.token(), offer).getResponse().getStatus()).isEqualTo(200);

        assertThat(requestStatus(mine)).isEqualTo(SwapRequestStatus.CANCELLED);
        assertThat(closedSentTo(a.clientId(), "SWAP_REQUEST_CLOSED", mine)).isTrue();
    }

    @Test @Order(14)
    @DisplayName("de fora da fila com espera (DEC-289): devolve expiresAt e morre no prazo escolhido")
    void outsideWithWaitDiesAtDeadline() throws Exception {
        Q a = enqueue();
        C r = client();
        MvcResult res = mvc.perform(post("/swap-offers").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", r.token())
                .content(mapper.writeValueAsString(new SwapOfferCreateRequest(null, UUID.fromString(professionalId),
                        serviceItemIds, SwapOfferDirection.EARLIER, 30)))).andReturn();
        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(201);
        JSONObject body = new JSONObject(res.getResponse().getContentAsString());
        String offer = body.getString("id");
        OffsetDateTime expiresAt = OffsetDateTime.parse(body.getString("expiresAt"));
        OffsetDateTime createdAt = OffsetDateTime.parse(body.getString("createdAt"));
        assertThat(java.time.Duration.between(createdAt, expiresAt)).isEqualTo(java.time.Duration.ofMinutes(30));

        lifecycle.sweep(createdAt.plusMinutes(29));
        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.OPEN);

        // 1 s depois: o banco guarda em microssegundos (arredonda) e o relogio do CI tem nanossegundos
        lifecycle.sweep(createdAt.plusMinutes(30).plusSeconds(1));
        assertThat(offerStatus(offer)).isEqualTo(SwapOfferStatus.EXPIRED);
        assertThat(closedSentTo(a.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
        assertThat(closedSentTo(r.clientId(), "SWAP_OFFER_CLOSED", offer)).isTrue();
    }

    @Test @Order(15)
    @DisplayName("de fora da fila: espera fora de 30, 60 ou 120 -> 422 QUEUE_SWAP_OFFER_NOT_ALLOWED")
    void outsideWithInvalidWait() throws Exception {
        C r = client();
        mvc.perform(post("/swap-offers").contentType(MediaType.APPLICATION_JSON).header("Authorization", r.token())
                        .content(mapper.writeValueAsString(new SwapOfferCreateRequest(null, UUID.fromString(professionalId),
                                serviceItemIds, SwapOfferDirection.EARLIER, 45))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("QUEUE_SWAP_OFFER_NOT_ALLOWED"));
    }

    @AfterAll
    void tearDown() {
        swapRequestRepository.deleteAll();
        swapOfferRepository.deleteAll();
    }
}
