package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Integration tests — queda-brusca-ao-ir-para-o-final (André, 08/11). Com 2 clientes na fila, o da vez sai da frente e o seguinte
 * sobe de uma vez (40 min de corte a frente dele). Toda saida da frente precisa registrar a queda brusca (DEC-128) do seguinte e
 * mandar o push SUDDEN_DROP: ir para o final, sair, cancelar e o profissional remover.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SuddenDropOnExitIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    @MockBean PushNotificationPublisher pushPublisher;

    private final Faker faker = new Faker();

    String ownerProfToken, professionalId, establishmentId;
    List<UUID> fortyMinutes;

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

        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerProfToken)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(
                                UUID.fromString(establishmentId), ServiceItemType.CORTE_TESOURA, "Corte e barba",
                                BigDecimal.valueOf(50), 40, null, null))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        this.fortyMinutes = List.of(UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id")));
    }

    @AfterEach
    void clearQueue() {
        swapOfferRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private Q enqueue() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(
                UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), fortyMinutes, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 40, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token())
                        .content(mapper.writeValueAsString(request)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), client.token(), client.id());
    }

    /** O da vez (A) sai da frente pela acao dada; o seguinte (B) precisa ter a queda registrada e receber o push. */
    private void assertSecondGetsSuddenDrop(java.util.function.Function<Q, MockHttpServletRequestBuilder> exit) throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        OffsetDateTime before = attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow().getScheduledTime();
        Mockito.clearInvocations(pushPublisher);

        int status = mvc.perform(exit.apply(a)).andReturn().getResponse().getStatus();
        assertThat(status).isBetween(200, 299);

        Attendance after = attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow();
        assertThat(after.getSuddenDropAt()).as("queda brusca registrada no seguinte").isNotNull();
        assertThat(after.getSuddenDropFrom().toInstant()).isEqualTo(before.toInstant());
        assertThat(after.isSuddenDropWindowOpen(OffsetDateTime.now()))
                .as("espera nova abaixo de 1 h: faixa de tolerancia (sem multa) aberta").isTrue();
        assertThat(after.isSuddenDropNotified()).as("o push SUDDEN_DROP saiu").isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> data = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(pushPublisher, Mockito.atLeastOnce()).notifyUser(
                Mockito.eq(UUID.fromString(b.clientId())), Mockito.anyString(), Mockito.anyString(), data.capture());
        assertThat(data.getAllValues()).anyMatch(m -> "SUDDEN_DROP".equals(m.get("type")));
    }

    @Test
    @DisplayName("ir para o final: o seguinte sobe e recebe a queda brusca (aviso e faixa)")
    void moveToEnd() throws Exception {
        assertSecondGetsSuddenDrop(a -> patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token()));
    }

    @Test
    @DisplayName("na janela da queda brusca o 'Nao chegou' fica bloqueado ate o fim da janela (409 NO_SHOW_TOO_EARLY)")
    void noShowBlockedDuringWindow() throws Exception {
        assertSecondGetsSuddenDrop(a -> patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token()));
        Attendance b = attendanceRepository.findAll().stream()
                .filter(x -> x.getSuddenDropAt() != null).findFirst().orElseThrow();

        JSONObject st = new JSONObject(mvc.perform(get("/attendances/{id}/no-show-status", b.getId())
                        .header("Authorization", ownerProfToken))
                .andReturn().getResponse().getContentAsString());
        assertThat(st.getBoolean("is_first")).isTrue();
        assertThat(st.getBoolean("can_mark_no_show")).isFalse();
        // nunca antes do fim da janela da queda (20 min do aviso); aqui o horario comunicado (o antigo) + 10 min ja passa dela
        assertThat(OffsetDateTime.parse(st.getString("available_at")).toInstant())
                .isAfterOrEqualTo(b.getSuddenDropWindowUntil().toInstant());

        int status = mvc.perform(patch("/attendances/{id}/no-show", b.getId()).header("Authorization", ownerProfToken))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(409);
    }

    @Test
    @DisplayName("sair da fila: o seguinte recebe a queda brusca")
    void leaveQueue() throws Exception {
        assertSecondGetsSuddenDrop(a -> delete("/attendances/{id}/leave-queue", a.id()).header("Authorization", a.token()));
    }

    @Test
    @DisplayName("cancelar: o seguinte recebe a queda brusca")
    void cancel() throws Exception {
        assertSecondGetsSuddenDrop(a -> put("/attendances/{id}/cancel", a.id()).header("Authorization", a.token()));
    }

    @Test
    @DisplayName("o profissional remove o da vez: o seguinte recebe a queda brusca")
    void removeByProfessional() throws Exception {
        assertSecondGetsSuddenDrop(a -> delete("/professional-queue/{id}/remove", a.id()).header("Authorization", ownerProfToken));
    }

    private int answer(Q who, String attendanceId, String action) throws Exception {
        return mvc.perform(post("/attendances/{id}/sudden-drop/" + action, attendanceId).header("Authorization", who.token()))
                .andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("queda brusca pela rota: so o dono do lugar responde; 'preciso de tempo' da as 3 opcoes; o 'ok' fecha a janela")
    void answersThroughTheRoute() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        Q c = enqueue();
        for (String action : List.of("ack", "need-time", "pass-turn")) {
            assertThat(answer(b, b.id(), action)).as(action + " sem queda aberta").isEqualTo(400);
        }
        assertThat(mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token()))
                .andReturn().getResponse().getStatus()).isBetween(200, 299);

        for (String action : List.of("ack", "need-time", "pass-turn")) {
            assertThat(answer(c, b.id(), action)).as(action + " no lugar de outra pessoa").isEqualTo(403);
            assertThat(mvc.perform(post("/attendances/{id}/sudden-drop/" + action, b.id())).andReturn().getResponse().getStatus())
                    .as(action + " sem token").isEqualTo(401);
        }
        MvcResult options = mvc.perform(post("/attendances/{id}/sudden-drop/need-time", b.id()).header("Authorization", b.token()))
                .andReturn();
        assertThat(options.getResponse().getStatus()).isEqualTo(200);
        var list = new JSONObject(options.getResponse().getContentAsString()).getJSONArray("options");
        assertThat(List.of(list.getJSONObject(0).getString("action"), list.getJSONObject(1).getString("action"),
                list.getJSONObject(2).getString("action"))).containsExactly("SWAP", "LEAVE_QUEUE", "MOVE_TO_END");

        assertThat(answer(b, b.id(), "ack")).isEqualTo(200);
        assertThat(attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow().getSuddenDropAt()).isNull();
        assertThat(answer(b, b.id(), "ack")).as("a janela ja fechou").isEqualTo(400);
        assertThat(answer(b, b.id(), "need-time")).as("a janela ja fechou").isEqualTo(400);
    }

    @Test
    @DisplayName("queda brusca, 'passar a vez' pela rota: cria um pedido de troca aberto")
    void passTurnThroughTheRoute() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        enqueue();
        assertThat(mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token()))
                .andReturn().getResponse().getStatus()).isBetween(200, 299);
        assertThat(answer(b, b.id(), "pass-turn")).isEqualTo(201);
        assertThat(swapOfferRepository.count()).isEqualTo(1);
    }
}
