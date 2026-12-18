package com.ospaulos.vupth.integrations.attendance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.queue.offer.dto.request.SwapOfferCreateRequest;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferStatus;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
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
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferNoticeRepository;
import com.ospaulos.vupth.domain.queue.offer.service.SwapOfferWaveService;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * pedido-unico-de-troca (DEC-294): o vizinho (±1) ve o pedido com qualquer duracao, um cliente nao ve quem e o outro,
 * o "Esteja na loja em N minutos", a recusa (some para quem recusou; quem pediu e avisado uma vez) e as ondas de push
 * (quem ja viu fica fora).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PedidoUnicoDeTrocaIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired SwapOfferNoticeRepository noticeRepository;
    @Autowired SwapOfferWaveService waves;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired UserRepository userRepository;
    @Autowired ServiceItemRepository serviceItemRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    @MockBean PushNotificationPublisher pushPublisher;
    @MockBean QueueWebSocketPublisher wsPublisher;

    private final Faker faker = new Faker();

    String ownerProfToken, professionalId, establishmentId;
    List<UUID> serviceItemIds;

    private record Q(String id, String token, String clientId) {}

    @BeforeAll
    void setup() throws Exception {
        var ownerProf = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerProfToken = ownerProf.token();
        this.professionalId = ownerProf.id();
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerProfToken);
        this.establishmentId = estab.id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerProfToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        var s1 = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        this.serviceItemIds = List.of(UUID.fromString(s1.id()));
    }

    @BeforeEach
    void reset() {
        TestUserUtils.startShift(professionalRepository, establishmentId);
        clearQueue();
        Mockito.clearInvocations(wsPublisher, pushPublisher);
    }

    // ── Helpers ───────────────────────────────────────────────────

    /** Entra na fila com a duracao dada (minutos). */
    private Q enqueue(int minutes) throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(
                UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(user.id()), serviceItemIds, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 30, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", user.token()).content(mapper.writeValueAsString(request)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        String id = new JSONObject(r.getResponse().getContentAsString()).getString("id");
        var a = attendanceRepository.findById(UUID.fromString(id)).orElseThrow();
        a.setEstimatedMinutes(minutes);
        attendanceRepository.save(a);
        return new Q(id, user.token(), user.id());
    }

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

    private String offer(Q q, SwapOfferDirection direction) throws Exception {
        MvcResult r = mvc.perform(post("/swap-offers").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", q.token())
                .content(mapper.writeValueAsString(new SwapOfferCreateRequest(UUID.fromString(q.id()), null, null, direction))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return new JSONObject(r.getResponse().getContentAsString()).getString("id");
    }

    /** O que o cliente ve em GET /swap-offers?professionalId=. */
    private org.json.JSONArray visible(Q q) throws Exception {
        MvcResult r = mvc.perform(get("/swap-offers").param("professionalId", professionalId)
                .header("Authorization", q.token())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return new org.json.JSONArray(r.getResponse().getContentAsString());
    }

    private static boolean contains(org.json.JSONArray arr, String id) throws Exception {
        for (int i = 0; i < arr.length(); i++) {
            if (arr.getJSONObject(i).getString("id").equals(id)) {
                return true;
            }
        }
        return false;
    }

    private int pushesTo(String clientId, String type) {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> data = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(pushPublisher, Mockito.atLeast(0)).notifyUser(Mockito.eq(UUID.fromString(clientId)),
                Mockito.anyString(), Mockito.anyString(), data.capture());
        return (int) data.getAllValues().stream().filter(d -> type.equals(d.get("type"))).count();
    }

    // ── Testes ────────────────────────────────────────────────────

    @Test @Order(1)
    @DisplayName("vizinho (±1) ve o pedido com qualquer duracao; quem nao e vizinho, so com ate 10 min de diferenca")
    void neighborIgnoresDuration() throws Exception {
        Q a = enqueue(30);
        Q b = enqueue(60);  // vizinho de a, 30 min a mais
        Q c = enqueue(60);  // nao e vizinho, 30 min a mais
        Q d = enqueue(35);  // nao e vizinho, 5 min a mais
        String id = offer(a, SwapOfferDirection.LATER);

        assertThat(contains(visible(b), id)).as("vizinho: qualquer duracao").isTrue();
        assertThat(contains(visible(c), id)).as("longe e incompativel").isFalse();
        assertThat(contains(visible(d), id)).as("longe e compativel").isTrue();

        MvcResult accepted = mvc.perform(patch("/swap-offers/{id}/accept", id).header("Authorization", b.token())).andReturn();
        assertThat(accepted.getResponse().getStatus()).as("o vizinho aceita mesmo com 30 min a mais").isEqualTo(200);
        JSONObject body = new JSONObject(accepted.getResponse().getContentAsString());
        assertThat(body.isNull("requesterClientId")).as("quem aceitou nao ve quem pediu").isTrue();
    }

    @Test @Order(2)
    @DisplayName("anonimato e chegada: quem recebe nao ve os ids de quem pediu; mine e o N do 'Esteja na loja'")
    void anonymousAndArrival() throws Exception {
        Q a = enqueue(30);
        Q b = enqueue(30);
        String later = offer(a, SwapOfferDirection.LATER);

        JSONObject seen = visible(b).getJSONObject(0);
        assertThat(seen.getString("id")).isEqualTo(later);
        assertThat(seen.isNull("requesterClientId")).isTrue();
        assertThat(seen.isNull("requesterAttendanceId")).isTrue();
        assertThat(seen.getBoolean("mine")).isFalse();
        assertThat(seen.isNull("offeredTime")).isFalse();
        assertThat(seen.getInt("arrivalNoticeMinutes")).as("a e o primeiro com o profissional livre: agora").isZero();

        MvcResult mine = mvc.perform(get("/swap-offers/me").header("Authorization", a.token())).andReturn();
        JSONObject own = new org.json.JSONArray(mine.getResponse().getContentAsString()).getJSONObject(0);
        assertThat(own.getBoolean("mine")).isTrue();
        assertThat(own.getString("requesterClientId")).isEqualTo(a.clientId());
        assertThat(own.isNull("arrivalNoticeMinutes")).isTrue();

        // o aviso pelo WebSocket leva o id do pedido e nao diz quem pediu
        ArgumentCaptor<QueueNotification> n = ArgumentCaptor.forClass(QueueNotification.class);
        Mockito.verify(wsPublisher, Mockito.atLeastOnce()).notifyClient(Mockito.eq(UUID.fromString(b.clientId())), n.capture());
        assertThat(n.getAllValues()).anyMatch(x -> "SWAP_OFFER_CREATED".equals(x.type())
                && UUID.fromString(later).equals(x.swapId()) && UUID.fromString(b.id()).equals(x.attendanceId()));
    }

    @Test @Order(3)
    @DisplayName("previsao de 60 min ou mais: sem o aviso de chegada")
    void noArrivalNoticeFarBehind() throws Exception {
        Q a = enqueue(30);
        Q x = enqueue(40); // a + x = 70 min antes de y
        Q y = enqueue(30);
        String id = offer(x, SwapOfferDirection.LATER);
        org.json.JSONArray arr = visible(y);
        assertThat(contains(arr, id)).isTrue();
        assertThat(arr.getJSONObject(0).isNull("arrivalNoticeMinutes")).isTrue();
        assertThat(a.id()).isNotNull();
    }

    @Test @Order(4)
    @DisplayName("recusar: some para quem recusou, segue aberto aos outros; quem pediu e avisado uma vez so")
    void refuse() throws Exception {
        Q a = enqueue(30);
        Q b = enqueue(30);
        Q c = enqueue(30);
        String id = offer(a, SwapOfferDirection.LATER);

        assertThat(mvc.perform(patch("/swap-offers/{id}/refuse", id).header("Authorization", b.token()))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(contains(visible(b), id)).as("quem recusou deixa de ver").isFalse();
        assertThat(contains(visible(c), id)).as("os outros seguem vendo").isTrue();
        assertThat(swapOfferRepository.findById(UUID.fromString(id)).orElseThrow().getStatus()).isEqualTo(SwapOfferStatus.OPEN);
        assertThat(pushesTo(a.clientId(), "SWAP_OFFER_REFUSED")).isEqualTo(1);

        mvc.perform(patch("/swap-offers/{id}/refuse", id).header("Authorization", c.token())).andReturn();
        assertThat(pushesTo(a.clientId(), "SWAP_OFFER_REFUSED")).as("a segunda recusa nao avisa de novo").isEqualTo(1);

        assertThat(mvc.perform(patch("/swap-offers/{id}/refuse", id).header("Authorization", a.token()))
                .andReturn().getResponse().getStatus()).as("quem pediu nao recusa o proprio").isEqualTo(422);
    }

    @Test @Order(5)
    @DisplayName("ondas: o WebSocket vai na hora sem push; o vizinho na primeira onda; quem ja viu fica fora do push")
    void waves() throws Exception {
        Q a = enqueue(30);
        Q b = enqueue(30);
        Q c = enqueue(30);
        String id = offer(a, SwapOfferDirection.LATER);
        UUID offerId = UUID.fromString(id);

        assertThat(pushesTo(b.clientId(), "SWAP_OFFER_CREATED")).as("sem push na hora").isZero();
        var bNotice = noticeRepository.findBySwapOfferIdAndClientId(offerId, UUID.fromString(b.clientId())).orElseThrow();
        assertThat(bNotice.getWave()).as("o vizinho na primeira onda").isZero();

        assertThat(mvc.perform(post("/swap-offers/{id}/seen", id).header("Authorization", c.token()))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(waves.fireWave(offerId, 0, "msg")).isEqualTo(1);
        assertThat(pushesTo(b.clientId(), "SWAP_OFFER_CREATED")).isEqualTo(1);
        assertThat(pushesTo(c.clientId(), "SWAP_OFFER_CREATED")).as("ja viu").isZero();
        assertThat(waves.fireWave(offerId, 0, "msg")).as("nao repete").isZero();

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/swap-offers/{id}", id)
                .header("Authorization", a.token())).andReturn();
        assertThat(waves.fireWave(offerId, 0, "msg")).as("pedido encerrado: as ondas param").isZero();
    }

    @AfterAll
    void tearDown() {
        noticeRepository.deleteAll();
        swapOfferRepository.deleteAll();
    }
}
