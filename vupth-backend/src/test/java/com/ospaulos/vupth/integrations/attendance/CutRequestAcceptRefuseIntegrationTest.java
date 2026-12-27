package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.model.CutRequest;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests — BUG5 C2 "solicitar corte", fatia 2 (profissional aceita/recusa).
 *
 * accept: nasce um Attendance SCHEDULED na cauda (bypassa o gate C1); refuse: pedido vira REFUSED.
 * So o profissional dono, so PENDING (e nao-expirado no accept).
 */
@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CutRequestAcceptRefuseIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired AttendanceRepository attendanceRepository;

    private final Faker faker = new Faker();

    String clientToken, ownerProfToken, professionalId, establishmentId, serviceItemId;
    String anotherProfToken; // PROFESSIONAL de outra loja

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerProfToken = owner.token();
        this.professionalId = owner.id();
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerProfToken);
        this.establishmentId = estab.id();       // CLOSED por default -> permite solicitar corte
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerProfToken, establishmentId, "Prof A");
        var s = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        this.serviceItemId = s.id();

        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.clientToken = client.token();

        var another = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var anotherEstab = TestUserUtils.becomeOwner(mvc, mapper, faker, another.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, another.token(), anotherEstab.id(), "Prof B");
        this.anotherProfToken = another.token();

        log.info("[CutRequestAccept] setup — estab={} prof={}", establishmentId, professionalId);
    }

    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();     // FK resulting_attendance_id -> apaga o pedido antes
        attendanceRepository.deleteAll();
    }

    // ── Helpers ──────────────────────────────────────────────────

    /** Cliente cria um pedido de corte (loja fechada) e devolve o id. */
    private String createRequest() throws Exception {
        String body = "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"serviceItemIds\":[\"" + serviceItemId + "\"]}";
        MvcResult r = mvc.perform(post("/attendances/cut-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return new JSONObject(r.getResponse().getContentAsString()).getString("id");
    }

    private MvcResult decide(String id, String verb, String token) throws Exception {
        return mvc.perform(patch("/attendances/cut-requests/{id}/{verb}", id, verb)
                        .header("Authorization", token))
                .andReturn();
    }

    private long queueSize() {
        return attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(
                UUID.fromString(professionalId), UUID.fromString(establishmentId)).size();
    }

    // ── Casos ────────────────────────────────────────────────────

    @Test
    @Order(10)
    @DisplayName("aceite -> 200 ACCEPTED + nasce Attendance SCHEDULED na fila")
    void accept_createsScheduledAttendance() throws Exception {
        String id = createRequest();
        assertThat(queueSize()).isZero();

        mvc.perform(patch("/attendances/cut-requests/{id}/accept", id)
                        .header("Authorization", ownerProfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.resulting_attendance_id").exists());

        assertThat(queueSize()).isEqualTo(1);
    }

    @Test
    @Order(15)
    @DisplayName("DEC-27: pedido para outro dia (sem vencimento) -> o aceite funciona, sem tratar o nulo como vencido")
    void acceptNoExpiryRequest() throws Exception {
        String tomorrow = com.ospaulos.vupth.domain.shared.BusinessClock.at(
                com.ospaulos.vupth.domain.shared.BusinessClock.today().plusDays(1), java.time.LocalTime.of(10, 0)).toString();
        String body = "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"serviceItemIds\":[\"" + serviceItemId + "\"],\"desiredTime\":\"" + tomorrow + "\"}";
        MvcResult r = mvc.perform(post("/attendances/cut-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        String id = new JSONObject(r.getResponse().getContentAsString()).getString("id");

        MvcResult accepted = mvc.perform(patch("/attendances/cut-requests/{id}/accept", id)
                        .header("Authorization", ownerProfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andReturn();

        // aceite-vira-agendamento: o pedido de outro dia vira INTENTION naquele horario, nao entra na fila de hoje.
        UUID attendanceId = UUID.fromString(new JSONObject(accepted.getResponse().getContentAsString())
                .getString("resulting_attendance_id"));
        var attendance = attendanceRepository.findById(attendanceId).orElseThrow();
        assertThat(attendance.getStatus()).isEqualTo(com.ospaulos.vupth.domain.attendance.AttendanceStatus.INTENTION);
        assertThat(attendance.getDesiredTime().toInstant())
                .isEqualTo(java.time.OffsetDateTime.parse(tomorrow).toInstant());
        assertThat(queueSize()).isZero();
    }

    @Test
    @Order(16)
    @DisplayName("aceite-vira-agendamento: outro dia fora do expediente -> 422 do agendamento, e o pedido segue PENDING")
    void acceptOtherDayOutsideHours_keepsPending() throws Exception {
        // A loja passa a ter expediente 09-18 todo dia (os casos seguintes nao dependem de horario).
        StringBuilder days = new StringBuilder();
        for (java.time.DayOfWeek day : java.time.DayOfWeek.values()) {
            days.append(String.format("{\"day\":\"%s\",\"closed\":false,\"opens\":\"09:00\",\"closes\":\"18:00\"},", day));
        }
        mvc.perform(put("/establishment/{id}/hours/weekly", establishmentId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerProfToken)
                        .content("{\"days\":[" + days.substring(0, days.length() - 1) + "]}"))
                .andExpect(status().isOk());
        // Depois de amanha: o aceite do caso anterior ja liberou o dia seguinte (DEC-484).
        String dayAfterAt3am = com.ospaulos.vupth.domain.shared.BusinessClock.at(
                com.ospaulos.vupth.domain.shared.BusinessClock.today().plusDays(2), java.time.LocalTime.of(3, 0)).toString();
        String body = "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"serviceItemIds\":[\"" + serviceItemId + "\"],\"desiredTime\":\"" + dayAfterAt3am + "\"}";
        MvcResult r = mvc.perform(post("/attendances/cut-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        String id = new JSONObject(r.getResponse().getContentAsString()).getString("id");

        mvc.perform(patch("/attendances/cut-requests/{id}/accept", id)
                        .header("Authorization", ownerProfToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INTENTION_OUTSIDE_BUSINESS_HOURS"));

        assertThat(cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus())
                .isEqualTo(com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus.PENDING);
        assertThat(attendanceRepository.count()).isZero();    }

    @Test
    @Order(20)
    @DisplayName("recusa -> 200 REFUSED + nenhum atendimento criado")
    void refuse_noAttendance() throws Exception {
        String id = createRequest();

        mvc.perform(patch("/attendances/cut-requests/{id}/refuse", id)
                        .header("Authorization", ownerProfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUSED"));

        assertThat(queueSize()).isZero();
    }

    @Test
    @Order(30)
    @DisplayName("aceitar duas vezes -> 409 CUT_REQUEST_NOT_PENDING")
    void acceptTwice_conflict() throws Exception {
        String id = createRequest();
        decide(id, "accept", ownerProfToken);
        assertThat(decide(id, "accept", ownerProfToken).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    @Order(40)
    @DisplayName("profissional de outra loja -> 403")
    void notOwner_forbidden() throws Exception {
        String id = createRequest();
        assertThat(decide(id, "accept", anotherProfToken).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    @Order(50)
    @DisplayName("pedido vencido -> 409 CUT_REQUEST_EXPIRED (aceite defensivo, sem timer)")
    void expired_conflict() throws Exception {
        String id = createRequest();
        // Envelhece o pedido direto no banco (o timer da fatia 3 ainda nao existe).
        CutRequest cut = cutRequestRepository.findById(UUID.fromString(id)).orElseThrow();
        cut.setExpiresAt(OffsetDateTime.now().minusMinutes(1));
        cutRequestRepository.save(cut);

        MvcResult res = decide(id, "accept", ownerProfToken);
        assertThat(res.getResponse().getStatus()).isEqualTo(409);
        assertThat(res.getResponse().getContentAsString()).contains("CUT_REQUEST_EXPIRED");
        assertThat(cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus())
                .isEqualTo(CutRequestStatus.EXPIRED);
    }

    @Test
    @Order(60)
    @DisplayName("inexistente -> 404")
    void notFound() throws Exception {
        assertThat(decide(UUID.randomUUID().toString(), "accept", ownerProfToken)
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @Order(90)
    @DisplayName("aceitar quatro vezes ao mesmo tempo -> um 200, tres 409, um atendimento so")
    void acceptTogether_onlyOneAttendance() throws Exception {
        String id = createRequest();
        java.util.concurrent.Callable<Integer> accept = () -> decide(id, "accept", ownerProfToken).getResponse().getStatus();

        assertThat(together(List.of(accept, accept, accept, accept))).containsExactly(200, 409, 409, 409);
        assertThat(attendanceRepository.count()).isEqualTo(1);
    }

    @Test
    @Order(91)
    @DisplayName("aceitar e o cliente cancelar ao mesmo tempo, 5 vezes -> um vence, e o atendimento so existe se foi o aceite")
    void acceptAndCancelTogether_oneWins() throws Exception {
        for (int i = 0; i < 5; i++) {
            String id = createRequest();
            assertThat(together(List.of(() -> decide(id, "accept", ownerProfToken).getResponse().getStatus(),
                    () -> decide(id, "cancel", clientToken).getResponse().getStatus()))).containsExactly(200, 409);
            boolean accepted = cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus()
                    == com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus.ACCEPTED;
            assertThat(attendanceRepository.count()).isEqualTo(accepted ? 1 : 0);
            clean();
        }
    }

    /** Dispara todos juntos e devolve os status, em ordem crescente. */
    private static List<Integer> together(List<java.util.concurrent.Callable<Integer>> calls) throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(calls.size());
        try {
            List<Integer> statuses = new java.util.ArrayList<>();
            for (var f : pool.invokeAll(calls)) {
                statuses.add(f.get());
            }
            return statuses.stream().sorted().toList();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(95)
    @DisplayName("DEC-507: apagar servico vale dali para a frente: some da lista e da escolha, o pendente e recusado, o agendado continua")
    void deleteServiceInARequest() throws Exception {
        String item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.CORTE_MAQUINA, "Corte a apagar", BigDecimal.valueOf(30)).id();
        String accepted = requestFor(clientToken, item);
        decide(accepted, "accept", ownerProfToken);
        assertThat(queueSize()).isEqualTo(1);
        String other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        String pending = requestFor(other, item);
        String untouched = createRequest(); // outro servico: segue pendente

        assertThat(delete(item)).isEqualTo(204);
        assertThat(delete(item)).as("ja apagado").isEqualTo(404);

        assertThat(statusOf(pending)).isEqualTo("REFUSED");
        assertThat(statusOf(untouched)).isEqualTo("PENDING");
        assertThat(queueSize()).as("quem ja entrou continua").isEqualTo(1);
        // o apagado nao volta em lista nem em escolha nenhuma
        for (String list : List.of("/professional/" + professionalId + "/service-items",
                "/establishment/id/" + establishmentId + "/professionals-with-queue")) {
            var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(list)
                    .header("Authorization", ownerProfToken)).andReturn().getResponse();
            assertThat(response.getStatus()).as(list).isEqualTo(200);
            // na loja, quem ja estava marcado segue com o servico dele na fila: so a escolha e conferida
            List<String> choices = com.jayway.jsonpath.JsonPath.read(response.getContentAsString(),
                    list.startsWith("/professional/") ? "$[*].id" : "$.professionals[*].service_items[*].id");
            assertThat(choices).as(list).isNotEmpty().doesNotContain(item);
        }
        mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON).header("Authorization", other)
                .content(requestBody(item))).andExpect(status().isNotFound());
        // o nome volta a ficar livre
        TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerProfToken,
                ServiceItemType.CORTE_MAQUINA, "Corte a apagar", BigDecimal.valueOf(30));
    }

    private String requestBody(String item) {
        return "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"serviceItemIds\":[\"" + item + "\"]}";
    }

    private String requestFor(String token, String item) throws Exception {
        return new JSONObject(mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", token).content(requestBody(item))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).getString("id");
    }

    private int delete(String item) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/professional-queue/{profId}/service-items/{itemId}", professionalId, item)
                .header("Authorization", ownerProfToken)).andReturn().getResponse().getStatus();
    }

    private String statusOf(String id) {
        return cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus().name();
    }
}
