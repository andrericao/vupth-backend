package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.CreateIntentionRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * agenda-pelo-profissional (DEC-299): o profissional agenda cliente em data futura, com ou sem app; conflito avisa e ele decide;
 * o horario marcado bloqueia o cliente com app; na entrada da fila o horario e garantido.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProfessionalBookingIntegrationTest {

    private static final String BASE = "/attendances/intentions/professional/me";

    @Autowired com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository professionalRepository;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired TransactionTemplate tx;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired AttendanceService attendanceService;
    @Autowired com.ospaulos.vupth.domain.queue.service.QueueService queueService;

    @Autowired com.ospaulos.vupth.domain.attendance.startcode.StartCodeService startCodeService;

    private final Faker faker = new Faker();

    String token, professionalId, establishmentId, serviceId;
    /** Meio-dia UTC de daqui a 40 dias: alem dos 30 do cliente, sem borda de meia-noite. */
    final OffsetDateTime base = OffsetDateTime.now(ZoneOffset.UTC).plusDays(40)
            .withHour(12).withMinute(0).withSecond(0).withNano(0);

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        token = owner.token();
        professionalId = owner.id();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, establishmentId, "Owner Professional");
        TestUserUtils.releaseAgenda(tx, professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        serviceId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, token,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id(); // 30 min
        TestUserUtils.setStatusAndHours(tx, establishmentRepository, establishmentId, OpenStatus.OPEN,
                LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);
    }

    private Map<String, Object> body(String name, OffsetDateTime when) {
        Map<String, Object> body = new HashMap<>();
        body.put("client_name", name);
        body.put("serviceItemIds", List.of(serviceId));
        body.put("desiredTime", when.toString());
        return body;
    }

    private ResultActions book(Map<String, Object> body) throws Exception {
        return mvc.perform(post(BASE).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private UUID booked(Map<String, Object> body) throws Exception {
        return UUID.fromString(new JSONObject(book(body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).getString("id"));
    }

    private ResultActions clientBooks(String clientToken, OffsetDateTime when) throws Exception {
        return mvc.perform(post("/attendances/intentions").header("Authorization", clientToken)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new CreateIntentionRequest(
                        UUID.fromString(professionalId), List.of(UUID.fromString(serviceId)), when))));
    }

    @Test
    @Order(10)
    @DisplayName("sem app: 201 alem dos 30 dias, com telefone; aparece na agenda dele")
    void bookGuest() throws Exception {
        Map<String, Object> body = body("  Seu Zé  ", base);
        body.put("client_phone", "11999990000");
        book(body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("INTENTION"))
                .andExpect(jsonPath("$.clientName").value("Seu Zé"))
                .andExpect(jsonPath("$.client_phone").value("11999990000"))
                .andExpect(jsonPath("$.booked_by_professional").value(true))
                .andExpect(jsonPath("$.prepay_required").value(false));

        mvc.perform(get(BASE).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intentions[0].booked_by_professional").value(true))
                .andExpect(jsonPath("$.intentions[0].client_phone").value("11999990000"));
    }

    @Test
    @Order(20)
    @DisplayName("conflito: 409 com a lista; confirm_conflict marca assim mesmo no mesmo horario")
    void conflictWarnsAndProfessionalDecides() throws Exception {
        Map<String, Object> body = body("Maria", base.plusMinutes(15));
        book(body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_CONFLICT"))
                .andExpect(jsonPath("$.conflicts[0].type").value("APPOINTMENT"))
                .andExpect(jsonPath("$.conflicts[0].client_name").value("Seu Zé"))
                .andExpect(jsonPath("$.conflicts[0].duration_minutes").value(30));
        body.put("confirm_conflict", true);
        UUID id = booked(body);
        assertTrue(attendanceRepository.findById(id).orElseThrow().getScheduledTime().isEqual(base.plusMinutes(15)));
    }

    @Test
    @Order(30)
    @DisplayName("fora do horario tambem avisa")
    void outsideHoursWarns() throws Exception {
        TestUserUtils.setStatusAndHours(tx, establishmentRepository, establishmentId, OpenStatus.OPEN,
                LocalTime.of(8, 0), LocalTime.of(9, 0));
        try {
            book(body("Ana", base.plusDays(1))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.conflicts[0].type").value("OUTSIDE_HOURS"));
        } finally {
            TestUserUtils.setStatusAndHours(tx, establishmentRepository, establishmentId, OpenStatus.OPEN,
                    LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);
        }
    }

    @Test
    @Order(40)
    @DisplayName("recusas: 91 dias, passado, sem nome e cliente que ele nunca atendeu")
    void refusals() throws Exception {
        book(body("Ana", OffsetDateTime.now().plusDays(91))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INTENTION_HORIZON_EXCEEDED"));
        book(body("Ana", OffsetDateTime.now().minusHours(1))).andExpect(status().isBadRequest());
        book(body("   ", base.plusDays(2))).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BOOKING_CLIENT_NAME_REQUIRED"));
        Map<String, Object> stranger = body(null, base.plusDays(2));
        stranger.put("client_id", TestUserUtils.registerAndLoginUser(mvc, mapper, faker).id());
        book(stranger).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BOOKING_CLIENT_NOT_KNOWN"));
    }

    @Test
    @Order(50)
    @DisplayName("cliente com app nao marca por cima do horario do profissional")
    void clientBlocked() throws Exception {
        OffsetDateTime when = OffsetDateTime.now(ZoneOffset.UTC).plusDays(5).withHour(12).withMinute(0).withNano(0);
        booked(body("Caderno", when));
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        clientBooks(client.token(), when.plusMinutes(10)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_SLOT_TAKEN"));
        clientBooks(client.token(), when.plusMinutes(30)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.booked_by_professional").value(false));

        // com app: agora ele e conhecido, entra na sugestao e pode ser agendado pelo cadastro
        mvc.perform(get(BASE + "/clients").header("Authorization", token)).andExpect(status().isOk());
        Map<String, Object> withApp = body(null, when.plusDays(1));
        withApp.put("client_id", client.id());
        book(withApp).andExpect(status().isCreated()).andExpect(jsonPath("$.clientId").value(client.id()));
    }

    @Test
    @Order(60)
    @DisplayName("sugestao: nomes ja usados, uma vez cada")
    void suggestions() throws Exception {
        booked(body("seu zé", base.plusDays(3)));
        JSONArray names = new JSONArray(mvc.perform(get(BASE + "/clients").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long ze = 0;
        for (int i = 0; i < names.length(); i++) {
            if (names.getJSONObject(i).getString("client_name").equalsIgnoreCase("seu zé")) {
                ze++;
            }
        }
        assertEquals(1, ze);
    }

    @Test
    @Order(70)
    @DisplayName("cancelar: 204 no que ele marcou; 409 de novo ou no que o cliente marcou; 404 inexistente")
    void cancel() throws Exception {
        UUID id = booked(body("Apagar", base.plusDays(4)));
        mvc.perform(delete(BASE + "/" + id).header("Authorization", token)).andExpect(status().isNoContent());
        assertEquals(AttendanceStatus.CANCELLED, attendanceRepository.findById(id).orElseThrow().getStatus());
        mvc.perform(delete(BASE + "/" + id).header("Authorization", token)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_CANCELLABLE"));
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String own = clientBooks(client.token(), OffsetDateTime.now(ZoneOffset.UTC).plusDays(7).withHour(15))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        mvc.perform(delete(BASE + "/" + new JSONObject(own).getString("id")).header("Authorization", token))
                .andExpect(status().isConflict());
        mvc.perform(delete(BASE + "/" + UUID.randomUUID()).header("Authorization", token))
                .andExpect(status().isNotFound());
    }

    @Test
    @Order(80)
    @DisplayName("chao duro, teto de espera: na entrada da fila, quem e da fila so fica na frente se o agendado comecar ate horario + 30")
    void guaranteedOnPromotion() throws Exception {
        UUID first = walkIn("Curto");      // termina aos 30 min
        UUID second = walkIn("Medio");     // termina aos 60 min: agendado (40) comeca as 60, dentro de 40 + 30
        UUID third = walkIn("Depois");     // terminaria aos 90: passaria do teto (70), fica atras
        UUID id = booked(confirmed(body("Marcado", OffsetDateTime.now().plusMinutes(40))));

        attendanceService.promoteIntention(id).orElseThrow();

        List<UUID> queue = attendanceRepository
                .findWaitingQueueByProfessionalAndEstablishment(UUID.fromString(professionalId),
                        UUID.fromString(establishmentId))
                .stream().map(Attendance::getId).toList();
        assertEquals(List.of(first, second, id, third), queue);
    }

    @Test
    @Order(85)
    @DisplayName("DEC-313: tolerancia escolhida por quem agenda (0): quem e da fila e passaria do horario fica atras")
    void chosenTolerance() throws Exception {
        clearQueue();
        UUID first = walkIn("Curto0");     // termina aos 30
        UUID second = walkIn("Medio0");    // terminaria aos 60: com tolerancia 0, passa do horario (40)
        Map<String, Object> b = confirmed(body("Sem folga", OffsetDateTime.now().plusMinutes(40)));
        b.put("tolerance_minutes", 0);
        String created = book(b).andExpect(status().isCreated())
                .andExpect(jsonPath("$.tolerance_minutes").value(0)).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(new JSONObject(created).getString("id"));

        attendanceService.promoteIntention(id).orElseThrow();

        assertEquals(List.of(first, id, second), waitingIds());
        Map<String, Object> invalid = confirmed(body("Invalida", OffsetDateTime.now().plusDays(2)));
        invalid.put("tolerance_minutes", 181);
        book(invalid).andExpect(status().isUnprocessableEntity());
    }

    @Test
    @Order(90)
    @DisplayName("DEC-313, codigo ligado: antes da hora, o agendado com app so comeca com o codigo; sem app, comeca; a previsao nao antecipa")
    void neverStartsBeforeAppointmentWithoutPresence() throws Exception {
        startCodeRequired(true);
        clearQueue();
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        clientBooks(client.token(), OffsetDateTime.now(ZoneOffset.UTC).plusDays(8).withHour(15).withMinute(10).withSecond(0).withNano(0))
                .andExpect(status().isCreated()); // agora ele e conhecido do profissional
        OffsetDateTime at = OffsetDateTime.now().plusMinutes(20).withNano(0);
        Map<String, Object> withApp = confirmed(body(null, at));
        withApp.put("client_id", client.id());
        UUID app = booked(withApp);
        UUID guest = booked(confirmed(body("Sem App", at.plusMinutes(30))));
        attendanceService.promoteIntention(app).orElseThrow();
        attendanceService.promoteIntention(guest).orElseThrow();
        queueService.recalculateAfterQueueChange(UUID.fromString(professionalId));

        // a previsao do agendado e o horario dele, nao "agora"
        assertFalse(attendanceRepository.findById(app).orElseThrow().getScheduledTime().isBefore(at));

        // com app, sem codigo: recusa antes da hora
        mvc.perform(patch("/attendances/" + app + "/start").header("Authorization", token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("START_BEFORE_APPOINTMENT"));

        // sem app: o profissional inicia antes (o cliente esta ali)
        mvc.perform(patch("/attendances/" + guest + "/start").header("Authorization", token))
                .andExpect(status().isOk());
        tx.executeWithoutResult(s -> {
            Attendance g = attendanceRepository.findById(guest).orElseThrow();
            g.setStatus(com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED);
            attendanceRepository.save(g);
        });

        // com app e o codigo do cliente (ele esta na loja): inicia antes da hora
        String code = new JSONObject(mvc.perform(get("/attendances/" + app + "/start-code")
                        .header("Authorization", client.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).getString("code");
        mvc.perform(patch("/attendances/" + app + "/start").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk());
        tx.executeWithoutResult(s -> {
            Attendance a = attendanceRepository.findById(app).orElseThrow();
            a.setStatus(com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED);
            attendanceRepository.save(a);
        });
    }

    @Test
    @Order(95)
    @DisplayName("DEC-378, codigo desligado: o agendado com app comeca antes da hora sem codigo, mesmo que o app ja tenha pedido um")
    void startsBeforeAppointmentWhenCodeIsOff() throws Exception {
        clearQueue();
        startCodeRequired(false);
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        clientBooks(client.token(), OffsetDateTime.now(ZoneOffset.UTC).plusDays(9).withHour(15).withMinute(10).withSecond(0).withNano(0))
                .andExpect(status().isCreated()); // agora ele e conhecido do profissional
        Map<String, Object> withApp = confirmed(body(null, OffsetDateTime.now().plusMinutes(20).withNano(0)));
        withApp.put("client_id", client.id());
        UUID app = booked(withApp);
        attendanceService.promoteIntention(app).orElseThrow();
        mvc.perform(get("/attendances/" + app + "/start-code").header("Authorization", client.token())).andExpect(status().isOk());

        mvc.perform(patch("/attendances/" + app + "/start").header("Authorization", token)).andExpect(status().isOk());

        assertEquals(com.ospaulos.vupth.domain.attendance.AttendanceStatus.IN_PROGRESS,
                attendanceRepository.findById(app).orElseThrow().getStatus());
    }

    /** A chave vupth.start-code.required, sem subir outro contexto. */
    private void startCodeRequired(boolean on) {
        org.springframework.test.util.ReflectionTestUtils.setField(
                org.springframework.test.util.AopTestUtils.<Object>getTargetObject(startCodeService), "required", on);
    }

    @AfterAll
    void startCodeBackToDefault() {
        startCodeRequired(false); // o contexto e reaproveitado pelas outras classes
    }

    private void clearQueue() {
        tx.executeWithoutResult(s -> attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(
                        UUID.fromString(professionalId), UUID.fromString(establishmentId))
                .forEach(a -> { a.setStatus(com.ospaulos.vupth.domain.attendance.AttendanceStatus.CANCELLED);
                    attendanceRepository.save(a); }));
    }

    private List<UUID> waitingIds() {
        return attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(
                        UUID.fromString(professionalId), UUID.fromString(establishmentId))
                .stream().map(Attendance::getId).toList();
    }

    private Map<String, Object> confirmed(Map<String, Object> body) {
        body.put("confirm_conflict", true);
        return body;
    }

    private UUID walkIn(String name) {
        var professional = UUID.fromString(professionalId);
        return tx.execute(s -> {
            var pro = professionalRepository.findById(professional).orElseThrow();
            return attendanceService.createGuestAttendance(
                    new com.ospaulos.vupth.api.attendance.dto.request.AttendanceGuestRequest(
                            pro.getEstablishment().getId(), professional, List.of(UUID.fromString(serviceId)), name),
                    pro, pro.getEstablishment()).getId();
        });
    }
}
