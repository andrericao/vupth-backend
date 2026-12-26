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
import com.ospaulos.vupth.domain.queue.vacancy.model.Vacancy;
import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyStatus;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyNoticeRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyWatchRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Integration tests — vaga-aberta-por-queda (DEC-191). Fila de 3 (A e B com 40 min, C com 20 min): A vai para o final, B sobe 40 min
 * (queda brusca) e o tempo livre vira vaga, oferecida a quem esta atras (C e A) e a quem monitora a loja. Muitos aceites no mesmo
 * instante: so um vence, os outros recebem 409 VACANCY_FILLED; o aceite repetido de quem venceu nao duplica; a sobra reabre.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VacancyIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired VacancyRepository vacancyRepository;
    @Autowired VacancyWatchRepository watchRepository;
    @Autowired VacancyNoticeRepository noticeRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @MockBean PushNotificationPublisher pushPublisher;

    private final Faker faker = new Faker();

    String ownerToken, professionalId, establishmentId;
    UUID corte, barba;

    private record Q(String id, String token, String clientId) {}

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerToken = owner.token();
        this.professionalId = owner.id();
        this.establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        this.corte = service(ServiceItemType.CORTE_TESOURA, "Corte", 40);
        this.barba = service(ServiceItemType.BARBA, "Barba", 20);
    }

    private UUID service(ServiceItemType type, String name, int minutes) throws Exception {
        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON).header("Authorization", ownerToken)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(UUID.fromString(establishmentId), type, name,
                                BigDecimal.valueOf(40), minutes, null, null))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id"));
    }

    /** Outras classes de teste tambem abrem vagas (toda queda brusca abre uma): comeca e termina limpo. */
    @BeforeEach
    @AfterEach
    void clear() {
        noticeRepository.deleteAll();
        vacancyRepository.deleteAll();
        watchRepository.deleteAll();
        swapOfferRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private Q enqueue(UUID serviceItem) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(serviceItem), AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 40,
                OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token()).content(mapper.writeValueAsString(request))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), client.token(), client.id());
    }

    /** Um cliente fora da fila que monitora vaga de barba em qualquer profissional da loja. */
    private String watcher() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        MvcResult r = mvc.perform(post("/vacancy-watches").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token())
                .content(new JSONObject().put("establishment_id", establishmentId).put("service_type", "BARBA").toString()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return client.token();
    }

    /** A vai para o final: B sobe 40 min e a vaga abre. Devolve A, B, C. */
    private List<Q> dropOpensVacancy() throws Exception {
        Q a = enqueue(corte);
        Q b = enqueue(corte);
        Q c = enqueue(barba);
        mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token())).andReturn();
        return List.of(a, b, c);
    }

    private JSONArray mine(String token) throws Exception {
        return new JSONArray(mvc.perform(get("/vacancies/me").header("Authorization", token)).andReturn()
                .getResponse().getContentAsString());
    }

    private MvcResult accept(String token, String vacancyId, UUID serviceItem) throws Exception {
        JSONObject body = new JSONObject();
        if (serviceItem != null) body.put("service_item_id", serviceItem.toString());
        return mvc.perform(post("/vacancies/{id}/accept", vacancyId).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(body.toString())).andReturn();
    }

    @Test
    @DisplayName("a queda brusca abre a vaga do tempo livre (40 min) e a oferece a quem cabe atras e a quem monitora; quem nao recebeu leva 404")
    void dropOpensAndOffers() throws Exception {
        String w = watcher();
        List<Q> q = dropOpensVacancy();
        List<Vacancy> open = vacancyRepository.findAll().stream()
                .filter(v -> v.getStatus() == VacancyStatus.OPEN && v.getProfessionalId().toString().equals(professionalId)).toList();
        assertThat(open).hasSize(1);
        assertThat(open.get(0).getSourceAttendanceId().toString()).isEqualTo(q.get(1).id());

        JSONArray forC = mine(q.get(2).token());
        assertThat(forC.length()).isEqualTo(1);
        assertThat(forC.getJSONObject(0).getLong("freeMinutes")).isBetween(38L, 40L);
        assertThat(mine(w).length()).as("o monitoramento recebe a vaga").isEqualTo(1);

        var stranger = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        assertThat(accept(stranger.token(), open.get(0).getId().toString(), barba).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("muitos aceites no mesmo instante: so um vence (200); os outros 409 VACANCY_FILLED; o aceite repetido de quem venceu nao duplica")
    void onlyOneWins() throws Exception {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 4; i++) tokens.add(watcher());
        List<Q> q = dropOpensVacancy();
        tokens.add(q.get(2).token()); // C, na fila
        String vacancyId = myVacancy().getId().toString();

        ExecutorService pool = Executors.newFixedThreadPool(tokens.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> results = new ArrayList<>();
        for (String t : tokens) {
            UUID item = t.equals(q.get(2).token()) ? null : barba;
            results.add(pool.submit(() -> {
                start.await();
                return accept(t, vacancyId, item);
            }));
        }
        start.countDown();
        int ok = 0, filled = 0;
        String winnerToken = null;
        for (int i = 0; i < results.size(); i++) {
            MvcResult r = results.get(i).get(30, TimeUnit.SECONDS);
            int status = r.getResponse().getStatus();
            if (status == 200) {
                ok++;
                winnerToken = tokens.get(i);
            } else {
                assertThat(status).isEqualTo(409);
                assertThat(new JSONObject(r.getResponse().getContentAsString()).getString("code")).isEqualTo("VACANCY_FILLED");
                filled++;
            }
        }
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(filled).isEqualTo(tokens.size() - 1);

        long before = attendanceRepository.count();
        MvcResult again = accept(winnerToken, vacancyId, winnerToken.equals(q.get(2).token()) ? null : barba);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(attendanceRepository.count()).as("aceite repetido nao cria outro atendimento").isEqualTo(before);
    }

    @Test
    @DisplayName("preenchida em parte: C (20 min) leva a vaga de 40; os 20 que sobram viram vaga nova, oferecida a quem monitora")
    void remainderReopens() throws Exception {
        String w = watcher();
        List<Q> q = dropOpensVacancy();
        String vacancyId = myVacancy().getId().toString();

        MvcResult r = accept(q.get(2).token(), vacancyId, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(vacancyRepository.findById(UUID.fromString(vacancyId)).orElseThrow().getStatus()).isEqualTo(VacancyStatus.FILLED);

        JSONArray forW = mine(w);
        assertThat(forW.length()).isEqualTo(1);
        assertThat(forW.getJSONObject(0).getString("id")).isNotEqualTo(vacancyId);
        assertThat(forW.getJSONObject(0).getLong("freeMinutes")).isBetween(18L, 20L);

        // C ficou a frente de B na fila
        var waiting = attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(UUID.fromString(professionalId),
                UUID.fromString(establishmentId));
        assertThat(waiting.get(0).getId().toString()).isEqualTo(q.get(2).id());
    }

    @Test
    @DisplayName("o 'ok' de quem subiu fica com a vaga: ela sai da lista dos outros")
    void sourceOkTakesIt() throws Exception {
        String w = watcher();
        List<Q> q = dropOpensVacancy();
        int status = mvc.perform(post("/attendances/{id}/sudden-drop/ack", q.get(1).id()).header("Authorization", q.get(1).token()))
                .andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(200);
        assertThat(myVacancy().getStatus()).isEqualTo(VacancyStatus.FILLED);
        assertThat(mine(w).length()).isZero();
    }

    @Test
    @DisplayName("monitoramento: criar, listar e cancelar; o mesmo pedido repetido nao duplica")
    void watchCrud() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String body = new JSONObject().put("establishment_id", establishmentId).put("professional_id", professionalId)
                .put("service_type", "CORTE_TESOURA").toString();
        String id = new JSONObject(mvc.perform(post("/vacancy-watches").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token()).content(body)).andReturn().getResponse().getContentAsString()).getString("id");
        mvc.perform(post("/vacancy-watches").contentType(MediaType.APPLICATION_JSON).header("Authorization", client.token()).content(body));
        JSONArray list = new JSONArray(mvc.perform(get("/vacancy-watches/me").header("Authorization", client.token())).andReturn()
                .getResponse().getContentAsString());
        assertThat(list.length()).isEqualTo(1);
        assertThat(mvc.perform(delete("/vacancy-watches/{id}", id).header("Authorization", client.token())).andReturn()
                .getResponse().getStatus()).isEqualTo(204);
        assertThat(new JSONArray(mvc.perform(get("/vacancy-watches/me").header("Authorization", client.token())).andReturn()
                .getResponse().getContentAsString()).length()).isZero();
    }

    /** Monitora barba e corte num grupo com o modo dado; devolve o token. */
    private String groupWatcher(String mode) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        MvcResult r = mvc.perform(post("/vacancy-watches/group").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token())
                .content(new JSONObject().put("establishment_id", establishmentId)
                        .put("service_types", new JSONArray(List.of("BARBA", "CORTE_TESOURA"))).put("mode", mode).toString()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        JSONArray created = new JSONArray(r.getResponse().getContentAsString());
        assertThat(created.length()).isEqualTo(2);
        assertThat(created.getJSONObject(0).getString("groupId")).isEqualTo(created.getJSONObject(1).getString("groupId"));
        return client.token();
    }

    private int activeWatches(String token) throws Exception {
        return new JSONArray(mvc.perform(get("/vacancy-watches/me").header("Authorization", token)).andReturn()
                .getResponse().getContentAsString()).length();
    }

    @Test
    @DisplayName("2+ servicos, 'o que vier primeiro' (ANY): aceitar a barba cancela o monitoramento do corte do grupo")
    void groupAnyCancelsTheOthers() throws Exception {
        String w = groupWatcher("ANY");
        dropOpensVacancy();
        String vacancyId = myVacancy().getId().toString();
        assertThat(accept(w, vacancyId, barba).getResponse().getStatus()).isEqualTo(200);
        assertThat(activeWatches(w)).isZero();
    }

    @Test
    @DisplayName("2+ servicos, 'os dois' (ALL): aceitar a barba mantem o monitoramento do corte")
    void groupAllKeepsTheOthers() throws Exception {
        String w = groupWatcher("ALL");
        dropOpensVacancy();
        String vacancyId = myVacancy().getId().toString();
        assertThat(accept(w, vacancyId, barba).getResponse().getStatus()).isEqualTo(200);
        assertThat(activeWatches(w)).isEqualTo(1);
    }

    @Test
    @DisplayName("2+ servicos sem dizer o modo: 422 VACANCY_INVALID")
    void groupNeedsMode() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        MvcResult r = mvc.perform(post("/vacancy-watches/group").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token())
                .content(new JSONObject().put("establishment_id", establishmentId)
                        .put("service_types", new JSONArray(List.of("BARBA", "CORTE_TESOURA"))).toString()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
    }

    private void leave(Q q) throws Exception {
        assertThat(mvc.perform(delete("/attendances/{id}/leave-queue", q.id()).header("Authorization", q.token())).andReturn()
                .getResponse().getStatus()).isEqualTo(200);
    }

    private List<Vacancy> openOnes() {
        return vacancyRepository.findAll().stream()
                .filter(v -> v.getStatus() == VacancyStatus.OPEN && v.getProfessionalId().toString().equals(professionalId)).toList();
    }

    /** O push da vaga sai em ate 3 s (jitter). */
    private void assertPush(String clientId, String type) {
        org.mockito.Mockito.verify(pushPublisher, org.mockito.Mockito.timeout(6000)).notifyUser(
                org.mockito.ArgumentMatchers.eq(UUID.fromString(clientId)), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.argThat((java.util.Map<String, Object> d) -> type.equals(d.get("type"))));
    }

    @Test
    @DisplayName("desistencia (DEC-591): A sai da fila, a vaga abre e avisa quem esta atras; ele leva, e quem subiu recebe 'Vaga preenchida'")
    void leavingOpensAndNotifies() throws Exception {
        String w = watcher();
        Q a = enqueue(corte);
        Q b = enqueue(corte);
        Q c = enqueue(barba);
        leave(a);

        assertThat(openOnes()).singleElement().satisfies(v -> assertThat(v.getSourceAttendanceId().toString()).isEqualTo(b.id()));
        assertThat(mine(w).length()).as("quem monitora recebe").isEqualTo(1);
        assertPush(c.clientId(), "VACANCY_OPEN");

        assertThat(accept(c.token(), openOnes().get(0).getId().toString(), null).getResponse().getStatus()).isEqualTo(200);
        assertPush(b.clientId(), "VACANCY_FILLED");
    }

    @Test
    @DisplayName("quem subiu tambem sai: a vaga dele fecha (409 VACANCY_FILLED) e nao trava a proxima do profissional")
    void sourceLeavingDoesNotBlockTheNext() throws Exception {
        String w = watcher();
        List<Q> q = dropOpensVacancy();
        String first = myVacancy().getId().toString();
        for (Attendance waiting : attendanceRepository.findAll()) { // a fila esvazia sem ninguem olhar a vaga
            waiting.setStatus(AttendanceStatus.CANCELLED);
            attendanceRepository.save(waiting);
        }

        Q d = enqueue(corte);
        Q e = enqueue(corte);
        leave(d);

        assertThat(openOnes()).singleElement().satisfies(v -> assertThat(v.getSourceAttendanceId().toString()).isEqualTo(e.id()));
        assertThat(vacancyRepository.findById(UUID.fromString(first)).orElseThrow().getStatus()).isEqualTo(VacancyStatus.CLOSED);
        MvcResult late = accept(w, first, barba);
        assertThat(late.getResponse().getStatus()).isEqualTo(409);
        assertThat(new JSONObject(late.getResponse().getContentAsString()).getString("code")).isEqualTo("VACANCY_FILLED");
        assertThat(q).hasSize(3);
    }

    @Test
    @DisplayName("o horario da vaga passou sem ninguem aceitar: some da lista, o aceite da 409 e a proxima desistencia abre outra")
    void expiredDoesNotBlockTheNext() throws Exception {
        String w = watcher();
        dropOpensVacancy();
        Vacancy old = myVacancy();
        old.setStartsAt(OffsetDateTime.now().minusHours(2));
        old.setEndsAt(OffsetDateTime.now().minusHours(1));
        vacancyRepository.save(old);
        attendanceRepository.deleteAll();

        Q d = enqueue(corte);
        enqueue(corte);
        leave(d);

        assertThat(openOnes()).hasSize(1).noneMatch(v -> v.getId().equals(old.getId()));
        assertThat(accept(w, old.getId().toString(), barba).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    @DisplayName("o servico nao cabe na vaga: 422 VACANCY_DOES_NOT_FIT; aviso com a validade vencida nao recebe vaga")
    void doesNotFitAndExpiredWatch() throws Exception {
        String w = watcher();
        String late = watcher();
        var newest = watchRepository.findAll().stream().max(java.util.Comparator.comparing(x -> x.getCreatedAt())).orElseThrow();
        newest.setUntil(OffsetDateTime.now().minusMinutes(1));
        watchRepository.save(newest);
        dropOpensVacancy();
        assertThat(mine(late).length()).isZero();

        Vacancy v = myVacancy();
        v.setEndsAt(v.getStartsAt().plusMinutes(25)); // cabe a barba (20), nao o corte (40)
        vacancyRepository.save(v);
        MvcResult r = accept(w, v.getId().toString(), corte);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(new JSONObject(r.getResponse().getContentAsString()).getString("code")).isEqualTo("VACANCY_DOES_NOT_FIT");
    }

    /** A e B entram; passam {@code minutes} com o profissional parado; A desiste. So servicos de 40 min na loja. Devolve B. */
    private Q leaveAfter(int minutes) throws Exception {
        Q a = enqueue(corte);
        Q b = enqueue(corte);
        for (Attendance waiting : attendanceRepository.findAll()) {
            waiting.setScheduledTime(waiting.getScheduledTime().minusMinutes(minutes));
            attendanceRepository.save(waiting);
        }
        leave(a);
        return b;
    }

    @Test
    @DisplayName("servicos iguais: na hora a vaga abre; com o profissional parado ha 7 min a folga e de 33 e nao cabe um de 40: nao abre, e so quem subiu e avisado")
    void sameDurationAfterAFewMinutes() throws Exception {
        jdbc.update("UPDATE service_item SET estimated_minutes = 40 WHERE id = ?", barba);
        try {
            leaveAfter(0);
            assertThat(openOnes()).as("saiu na hora: cabe outro de 40").hasSize(1);
            clear();

            Q b = leaveAfter(7);
            assertThat(openOnes()).as("a folga vai ate o horario prometido a quem subiu").isEmpty();
            assertThat(attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow().isSuddenDropNotified()).isTrue();
        } finally {
            jdbc.update("UPDATE service_item SET estimated_minutes = 20 WHERE id = ?", barba);
        }
    }

    /** A vaga deste profissional (a mais antiga). */
    private Vacancy myVacancy() {
        return vacancyRepository.findAll().stream().filter(v -> v.getProfessionalId().toString().equals(professionalId))
                .min(java.util.Comparator.comparing(Vacancy::getCreatedAt)).orElseThrow();
    }
}
