package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.feature.AppFeature;
import com.ospaulos.vupth.domain.feature.AppFeatureRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** deixar-agindo (DEC-539 a 541), cenarios 4 a 9 e 17 da bateria, pela rota. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProcessingCycleIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AppFeatureRepository features;
    @Autowired AttendanceRepository attendances;
    @Autowired ProfessionalRepository professionals;
    @Autowired EstablishmentRepository establishments;
    @Autowired ProfessionalIntervalRepository intervals;
    @Autowired UserRepository users;

    private final Faker faker = new Faker();
    private String pro;
    private String professionalId;
    private String establishmentId;
    private String painting;
    private String haircut;
    private String threeTimes;

    private record Client(UUID attendance, String token) {}

    @BeforeAll
    void setup() throws Exception {
        setKey(true);
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        pro = owner.token();
        professionalId = owner.id();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro).id();
        TestUserUtils.openEstablishment(establishments, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionals, establishmentId);
        intervals.deleteAll(intervals.findByProfessional_Id(UUID.fromString(professionalId)));
        painting = service("Pintura", 60, 15);
        haircut = service("Corte", 30, null);
        threeTimes = service("Luzes", 60, 15, 10);
    }

    @BeforeEach
    void keyOn() {
        setKey(true);
    }

    @AfterEach
    void clearQueue() {
        attendances.deleteAll();
    }

    @AfterAll
    void keyOff() {
        setKey(false);
    }

    private void setKey(boolean on) {
        AppFeature f = features.findById("deixar_agindo").orElseThrow();
        f.apply(on, on ? 100 : 0, List.of(), List.of(), List.of(), null, OffsetDateTime.now());
        features.save(f);
    }

    private String service(String name, int total, Integer application) throws Exception {
        return service(name, total, application, null);
    }

    private String service(String name, int total, Integer application, Integer finishing) throws Exception {
        JSONObject body = new JSONObject().put("establishmentId", establishmentId).put("serviceItemType", "CORTE_MAQUINA")
                .put("customName", name).put("price", 50).put("estimatedMinutes", total);
        if (application != null) {
            body.put("application_minutes", application);
        }
        if (finishing != null) {
            body.put("finishing_minutes", finishing);
        }
        return new JSONObject(mvc.perform(post("/establishment/{id}/service-items", establishmentId).header("Authorization", pro)
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private Client enqueue(String serviceId, int minutes) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser user = users.findById(UUID.fromString(client.id())).orElseThrow();
        user.setFirstName("Bia"); // o cadastro nasce sem nome
        users.save(user);
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(UUID.fromString(serviceId)), AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), minutes, OffsetDateTime.now(), null);
        String id = new JSONObject(mvc.perform(post("/attendances").header("Authorization", client.token())
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        return new Client(UUID.fromString(id), client.token());
    }

    private ResultActions act(Client c, String action) throws Exception {
        return mvc.perform(patch("/attendances/{id}/" + action, c.attendance()).header("Authorization", pro));
    }

    private void ok(Client c, String... actions) throws Exception {
        for (String action : actions) {
            act(c, action).andExpect(status().isOk());
        }
    }

    private void refused(ResultActions result, int http, String code) throws Exception {
        result.andExpect(status().is(http)).andExpect(jsonPath("$.code").value(code));
    }

    private Attendance read(Client c) {
        return attendances.findById(c.attendance()).orElseThrow();
    }

    private void assertStatus(Client c, AttendanceStatus expected) {
        assertThat(read(c).getStatus()).isEqualTo(expected);
    }

    @Test
    @DisplayName("4: aplica, deixa agir pelo tempo do servico e finaliza sem revisar")
    void finishesWithoutReview() throws Exception {
        Client a = enqueue(painting, 60);
        ok(a, "start", "process");
        Attendance acting = read(a);
        assertThat(acting.getStatus()).isEqualTo(AttendanceStatus.PROCESSING);
        assertThat(acting.getProcessingEndsAt()).isEqualTo(acting.getProcessingStartedAt().plusMinutes(45));

        ok(a, "finish");
        Attendance done = read(a);
        assertThat(done.getStatus()).isEqualTo(AttendanceStatus.FINISHED);
        assertThat(done.getProcessingStartedAt()).isNull();
        refused(act(a, "finish"), 400, "ATTENDANCE_INVALID_STATUS");
    }

    @Test
    @DisplayName("5: revisa varias vezes, deixa agir mais com outro tempo e finaliza da revisao")
    void reviewsManyTimes() throws Exception {
        Client a = enqueue(painting, 60);
        ok(a, "start", "process", "review", "process", "review");
        assertThat(read(a).getReviewCount()).isEqualTo(2);

        mvc.perform(patch("/attendances/{id}/process", a.attendance()).header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content("{\"minutes\": 10}")).andExpect(status().isOk());
        Attendance acting = read(a);
        assertThat(acting.getProcessingEndsAt()).isEqualTo(acting.getProcessingStartedAt().plusMinutes(10));

        ok(a, "review", "finish");
        assertStatus(a, AttendanceStatus.FINISHED);
    }

    @Test
    @DisplayName("6, 7 e 9: varios agindo ao mesmo tempo, e finalizar um nao mexe nos outros")
    void manyActingAtOnce() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(painting, 60);
        Client c = enqueue(haircut, 30);
        ok(a, "start");
        refused(act(b, "start"), 409, "ATTENDANCE_ALREADY_IN_PROGRESS");
        ok(a, "process");
        ok(b, "start", "process");
        ok(c, "start");

        ok(a, "finish");
        assertStatus(a, AttendanceStatus.FINISHED);
        assertStatus(b, AttendanceStatus.PROCESSING);
        assertStatus(c, AttendanceStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("8: revisar com outro em atendimento para o outro, que volta sozinho ao deixar agir de novo ou finalizar")
    void reviewPausesTheOther() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(haircut, 30);
        ok(a, "start", "process");
        ok(b, "start");

        ok(a, "review");
        assertStatus(a, AttendanceStatus.IN_PROGRESS);
        assertThat(read(b).getStatus()).isEqualTo(AttendanceStatus.PAUSED);
        assertThat(read(b).getPausedByReviewOf()).isEqualTo(a.attendance());

        ok(a, "process");
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
        assertThat(read(b).getPausedByReviewOf()).isNull();

        ok(a, "review", "finish");
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
    }

    private ResultActions queue() throws Exception {
        return mvc.perform(get("/establishment/id/{id}/professionals-with-queue", establishmentId)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("a fila: quem age sai do atual e da espera e entra em processing_list, o que termina primeiro em cima")
    void queueShowsWhoIsActing() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(painting, 60);
        Client c = enqueue(haircut, 30);
        ok(a, "start");
        queue().andExpect(jsonPath("$.professionals[0].current_attendance.processing.application_minutes").value(15))
                .andExpect(jsonPath("$.professionals[0].processing_list").isEmpty())
                .andExpect(jsonPath("$.professionals[0].paused_attendance").doesNotExist());

        ok(a, "process");
        ok(b, "start");
        mvc.perform(patch("/attendances/{id}/process", b.attendance()).header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content("{\"minutes\": 5}")).andExpect(status().isOk());
        queue().andExpect(jsonPath("$.professionals[0].current_attendance").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.professionals[0].queue_count").value(1))
                .andExpect(jsonPath("$.professionals[0].processing_list.length()").value(2))
                .andExpect(jsonPath("$.professionals[0].processing_list[0].id").value(b.attendance().toString()))
                .andExpect(jsonPath("$.professionals[0].processing_list[0].processing.ends_at").isNotEmpty())
                .andExpect(jsonPath("$.professionals[0].processing_list[0].processing.review_count").value(0))
                .andExpect(jsonPath("$.professionals[0].processing_list[1].id").value(a.attendance().toString()));

        ok(c, "start");
        ok(a, "review");
        queue().andExpect(jsonPath("$.professionals[0].current_attendance.id").value(a.attendance().toString()))
                .andExpect(jsonPath("$.professionals[0].current_attendance.processing.review_count").value(1))
                .andExpect(jsonPath("$.professionals[0].paused_attendance.id").value(c.attendance().toString()))
                .andExpect(jsonPath("$.professionals[0].paused_attendance.processing").doesNotExist())
                .andExpect(jsonPath("$.professionals[0].processing_list.length()").value(1));
    }

    private int shownWait() throws Exception {
        return new JSONObject(queue().andReturn().getResponse().getContentAsString()).getJSONArray("professionals")
                .getJSONObject(0).getInt("estimated_wait_minutes");
    }

    @Test
    @DisplayName("a espera soma a aplicacao; quem age nao conta; na revisao conta o que falta do paralelo")
    void waitCountsOnlyWhatOccupiesTheProfessional() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(haircut, 30);
        Client c = enqueue(painting, 60);
        // a tela mostra 10 min a menos: 15 + 30 + 15
        assertThat(shownWait()).isBetween(49, 50);
        OffsetDateTime cutStart = read(b).getScheduledTime();
        assertThat(java.time.Duration.between(cutStart, read(c).getScheduledTime()).toMinutes()).isBetween(29L, 31L);

        ok(a, "start", "process");
        assertThat(shownWait()).isBetween(34, 35); // 30 + 15
        ok(b, "start");
        ok(a, "review");
        // sem finalizacao nao se sabe quanto a revisao leva: contam o corte pausado (30) e a fila (15)
        assertThat(shownWait()).isBetween(33, 35);
        ok(a, "finish");
        assertThat(shownWait()).isBetween(33, 35);
    }

    private ResultActions changeTime(Client c, String token, String minutes) throws Exception {
        return mvc.perform(patch("/attendances/{id}/processing-time", c.attendance()).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"minutes\": " + minutes + "}"));
    }

    @Test
    @DisplayName("DEC-548: o profissional muda o tempo de quem age, e a lista reordena pelo menor tempo")
    void changesTheActingTime() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(painting, 60);
        ok(a, "start");
        refused(changeTime(a, pro, "10"), 400, "ATTENDANCE_INVALID_STATUS");
        ok(a, "process");
        ok(b, "start", "process");
        OffsetDateTime started = read(b).getProcessingStartedAt();
        queue().andExpect(jsonPath("$.professionals[0].processing_list[0].id").value(a.attendance().toString()));

        OffsetDateTime before = OffsetDateTime.now();
        changeTime(b, pro, "10").andExpect(status().isOk());
        Attendance changed = read(b);
        assertThat(changed.getStatus()).isEqualTo(AttendanceStatus.PROCESSING);
        assertThat(changed.getProcessingStartedAt()).isEqualTo(started);
        assertThat(changed.getProcessingEndsAt()).isBetween(before.plusMinutes(10).minusSeconds(1), OffsetDateTime.now().plusMinutes(10));
        queue().andExpect(jsonPath("$.professionals[0].processing_list[0].id").value(b.attendance().toString()));

        for (String invalid : List.of("0", "1441", "null")) {
            refused(changeTime(b, pro, invalid), 422, "PROCESSING_TIME_INVALID");
        }
        changeTime(b, b.token(), "10").andExpect(status().isForbidden());
        setKey(false); // desligar no meio nao prende quem ja age
        changeTime(b, pro, "20").andExpect(status().isOk());
    }

    @Test
    @DisplayName("DEC-545: enquanto age, o cliente ve em atendimento, tambem pelo filtro")
    void clientSeesInProgressWhileItActs() throws Exception {
        Client a = enqueue(painting, 60);
        ok(a, "start", "process");
        for (String url : List.of("/attendances/client/me", "/attendances/client/me?status=IN_PROGRESS")) {
            mvc.perform(get(url).header("Authorization", a.token())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(a.attendance().toString()))
                    .andExpect(jsonPath("$[0].status").value("IN_PROGRESS"))
                    .andExpect(jsonPath("$[0].processingEndsAt").isNotEmpty()); // DEC-559
        }
        assertStatus(a, AttendanceStatus.PROCESSING);
        ok(a, "review");
        mvc.perform(get("/attendances/client/me").header("Authorization", a.token()))
                .andExpect(jsonPath("$[0].processingEndsAt").doesNotExist());
    }

    @Test
    @DisplayName("8: quem ja estava pausado a mao continua pausado, e retoma depois da revisao")
    void manualPauseStays() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(haircut, 30);
        ok(a, "start", "process");
        ok(b, "start", "pause");

        ok(a, "review");
        refused(act(b, "resume"), 409, "REVIEW_IN_PROGRESS");
        ok(a, "finish");
        assertStatus(b, AttendanceStatus.PAUSED);
        ok(b, "resume");
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("uma revisao por vez: revisar outro, pausar, retomar ou iniciar e 409 com quem esta em revisao, e nada muda")
    void oneReviewAtATime() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(painting, 60);
        Client c = enqueue(haircut, 30);
        ok(a, "start", "process");
        ok(b, "start", "process", "review");

        act(a, "review").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_IN_PROGRESS"))
                .andExpect(jsonPath("$.attendance_id").value(b.attendance().toString()))
                .andExpect(jsonPath("$.client_name").value("Bia"));
        refused(act(b, "pause"), 409, "REVIEW_IN_PROGRESS");
        refused(act(c, "start"), 409, "REVIEW_IN_PROGRESS");
        assertStatus(a, AttendanceStatus.PROCESSING);
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
        assertStatus(c, AttendanceStatus.SCHEDULED);
    }

    @Test
    @DisplayName("17: agindo, o cliente nao cancela, e o profissional nao fica Fora ate finalizar")
    void exitsFollowInAttendanceRules() throws Exception {
        Client a = enqueue(painting, 60);
        ok(a, "start", "process");

        int cancel = mvc.perform(put("/attendances/{id}/cancel", a.attendance()).header("Authorization", a.token()))
                .andReturn().getResponse().getStatus();
        assertThat(cancel).isBetween(400, 499);
        refused(act(a, "no-show"), 400, "ATTENDANCE_INVALID_STATUS");
        refused(mvc.perform(patch("/professional/me/status").header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"OFF\"}")), 409, "PROFESSIONAL_HAS_ACTIVE_ATTENDANCES");
        assertThat(attendances.countActiveByEstablishment(UUID.fromString(establishmentId))).isEqualTo(1);
        assertStatus(a, AttendanceStatus.PROCESSING);
    }

    @Test
    @DisplayName("fora de ordem, servico comum, tempo invalido, outro profissional e chave desligada")
    void refusals() throws Exception {
        Client a = enqueue(painting, 60);
        refused(act(a, "process"), 400, "ATTENDANCE_INVALID_STATUS");
        ok(a, "start");
        refused(act(a, "review"), 400, "ATTENDANCE_INVALID_STATUS");
        refused(mvc.perform(patch("/attendances/{id}/process", a.attendance()).header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content("{\"minutes\": 0}")), 422, "PROCESSING_TIME_INVALID");
        mvc.perform(patch("/attendances/{id}/process", a.attendance()).header("Authorization", a.token()))
                .andExpect(status().isForbidden());

        ok(a, "process");
        refused(act(a, "process"), 400, "ATTENDANCE_INVALID_STATUS");
        setKey(false); // desligou no meio: ninguem fica preso
        ok(a, "review", "finish");

        Client b = enqueue(painting, 60);
        ok(b, "start");
        refused(act(b, "process"), 404, "PROCESSING_DISABLED");
        ok(b, "finish");

        setKey(true);
        Client c = enqueue(haircut, 30);
        ok(c, "start");
        refused(act(c, "process"), 422, "SERVICE_WITHOUT_PROCESSING");
    }

    @Test
    @DisplayName("DEC-555: age pelo que sobra da aplicacao e da finalizacao; ela entra na espera e no horario previsto dos proximos")
    void finishingDelaysWhoComesNext() throws Exception {
        Client a = enqueue(threeTimes, 60);
        Client b = enqueue(haircut, 30);
        Client c = enqueue(haircut, 30);
        ok(a, "start", "process");
        Attendance acting = read(a);
        assertThat(acting.getProcessingEndsAt()).isEqualTo(acting.getProcessingStartedAt().plusMinutes(35));
        queue().andExpect(jsonPath("$.professionals[0].processing_list[0].processing.finishing_minutes").value(10));
        // dois cortes (60) e a finalizacao (10), menos a folga de 10 da tela
        assertThat(shownWait()).isBetween(59, 60);
        assertThat(java.time.Duration.between(read(b).getScheduledTime(), read(c).getScheduledTime()).toMinutes()).isEqualTo(30);

        ok(a, "review", "process"); // segunda demao: a finalizacao segue inteira e a previsao anda
        assertThat(shownWait()).isBetween(59, 60);
        mvc.perform(patch("/attendances/{id}/process", a.attendance()).header("Authorization", pro))
                .andExpect(status().isBadRequest());

        ok(a, "review");
        assertThat(shownWait()).isBetween(59, 60); // a finalizacao inteira, seja qual for a demora da revisao
        ok(a, "finishing");
        assertThat(shownWait()).isBetween(58, 60); // agora ela vai sendo gasta
        ok(a, "finish");
        assertThat(shownWait()).isBetween(49, 50);
    }

    @Test
    @DisplayName("DEC-555: o tempo agindo que vence durante o corte: a finalizacao vem antes do cliente seguinte")
    void overdueFinishingComesFirst() throws Exception {
        Client a = enqueue(threeTimes, 60);
        Client b = enqueue(haircut, 30);
        Client c = enqueue(haircut, 30);
        ok(a, "start");
        mvc.perform(patch("/attendances/{id}/process", a.attendance()).header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content("{\"minutes\": 20}")).andExpect(status().isOk());
        assertThat(java.time.Duration.between(read(b).getScheduledTime(), read(c).getScheduledTime()).toMinutes()).isEqualTo(40);

        changeTime(a, pro, "50").andExpect(status().isOk()); // vence depois do corte: o seguinte volta a vir logo atras
        assertThat(java.time.Duration.between(read(b).getScheduledTime(), read(c).getScheduledTime()).toMinutes()).isEqualTo(30);
    }

    @Test
    @DisplayName("DEC-555: comeca a finalizacao de quem age ou da revisao; o outro para e volta sozinho; nao conta como revisao")
    void startsTheFinishing() throws Exception {
        Client a = enqueue(painting, 60);
        Client b = enqueue(haircut, 30);
        ok(a, "start");
        refused(act(a, "finishing"), 400, "ATTENDANCE_INVALID_STATUS"); // ainda aplicando
        ok(a, "process");
        ok(b, "start");
        mvc.perform(patch("/attendances/{id}/finishing", a.attendance()).header("Authorization", a.token()))
                .andExpect(status().isForbidden());

        ok(a, "finishing");
        assertStatus(a, AttendanceStatus.IN_PROGRESS);
        assertThat(read(a).getReviewCount()).isNull();
        assertThat(read(b).getPausedByReviewOf()).isEqualTo(a.attendance());
        refused(act(b, "resume"), 409, "REVIEW_IN_PROGRESS");
        act(b, "resume").andExpect(content().string(org.hamcrest.Matchers.containsString("Termine o acabamento de Bia primeiro.")));
        refused(act(a, "finishing"), 400, "ATTENDANCE_INVALID_STATUS"); // toque repetido

        ok(a, "process"); // ainda nao estava pronto
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
        assertThat(read(a).getFinishingStartedAt()).isNull();
        ok(a, "review", "finishing");
        assertThat(read(a).getReviewCount()).isEqualTo(1);
        assertThat(read(b).getStatus()).isEqualTo(AttendanceStatus.PAUSED);
        ok(a, "finish");
        assertStatus(a, AttendanceStatus.FINISHED);
        assertStatus(b, AttendanceStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("DEC-555: a fila diz a etapa: aplicando, agindo, revisando e finalizando; quem espera nao tem")
    void queueShowsTheStage() throws Exception {
        String current = "$.professionals[0].current_attendance.processing.stage";
        Client a = enqueue(painting, 60);
        enqueue(painting, 60);
        ok(a, "start");
        queue().andExpect(jsonPath(current).value("APPLYING"))
                .andExpect(jsonPath("$.professionals[0].waiting_list[0].processing.application_minutes").value(15))
                .andExpect(jsonPath("$.professionals[0].waiting_list[0].processing.stage").doesNotExist());
        ok(a, "process");
        queue().andExpect(jsonPath("$.professionals[0].processing_list[0].processing.stage").value("PROCESSING"));
        ok(a, "review");
        queue().andExpect(jsonPath(current).value("REVIEWING"));
        ok(a, "finishing");
        queue().andExpect(jsonPath(current).value("FINISHING"));
    }
}
