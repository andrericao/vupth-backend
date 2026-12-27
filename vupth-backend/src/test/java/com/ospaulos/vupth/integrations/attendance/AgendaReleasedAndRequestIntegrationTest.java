package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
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
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.time.LocalTime;

/**
 * agenda-liberada-e-solicitacao (DEC-302): o pedido segura o horario (cruzamento de ate 10 min se ajusta; acima, 409), o cliente
 * ve e cancela o "aguardando", o aceite mostra antes quem entra e aceita o dia todo menos os recusados, e o aviso diario.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AgendaReleasedAndRequestIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired AttendanceRepository attendanceRepository;

    private final Faker faker = new Faker();
    private static final String OPEN = "\"closed\":false,\"opens\":\"08:00\",\"closes\":\"20:00\"";

    private String profToken, profId, establishmentId, serviceItemId, a, b, c;
    private LocalDate target;

    private static String week(DayOfWeek closedDay) {
        StringBuilder days = new StringBuilder();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (days.length() > 0) days.append(',');
            days.append("{\"day\":\"").append(d).append("\",").append(d == closedDay ? "\"closed\":true" : OPEN).append('}');
        }
        return "{\"days\":[" + days + "]}";
    }

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        profToken = owner.token();
        profId = owner.id();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, profToken).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, profToken, establishmentId, "Prof Dia");
        serviceItemId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, profToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id(); // 30 min
        a = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        b = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        c = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        target = BusinessClock.today().plusDays(3);
        mvc.perform(put("/establishment/" + establishmentId + "/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", profToken).content(week(null))).andExpect(status().isOk());
        // DEC-461 (opcao A): "solicitar" so existe para quem nao montou a semana; quem montou nao recebe pedido na folga
    }

    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private org.springframework.test.web.servlet.ResultActions ask(String token, LocalTime time) throws Exception {
        String body = "{\"professionalId\":\"" + profId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"serviceItemIds\":[\"" + serviceItemId + "\"],\"desiredTime\":\"" + BusinessClock.at(target, time) + "\"}";
        return mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(body));
    }

    private String id(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return new JSONObject(r.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private java.time.OffsetDateTime desired(String id) {
        return cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getDesiredTime();
    }

    @Test
    @Order(1)
    @DisplayName("o pedido segura o horario: cruzou ate 10 min, ajusta para depois o de quem pediu depois; acima disso, 409 AGENDA_SLOT_REQUESTED")
    void requestHoldsTheSlot() throws Exception {
        String first = id(ask(a, LocalTime.of(10, 0)));
        String second = id(ask(b, LocalTime.of(10, 20))); // cruza 10 min: vai para 10:30
        assertThat(desired(second)).isEqualTo(BusinessClock.at(target, LocalTime.of(10, 30)));
        assertThat(desired(first)).isEqualTo(BusinessClock.at(target, LocalTime.of(10, 0)));
        ask(c, LocalTime.of(10, 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_SLOT_REQUESTED"));
        ask(c, LocalTime.of(9, 35)).andExpect(status().isConflict()) // so caberia as 09:30: o app nunca adianta (DEC-515)
                .andExpect(jsonPath("$.code").value("AGENDA_SLOT_REQUESTED"));
    }

    @Test
    @Order(2)
    @DisplayName("o cliente ve o aguardando e cancela sem multa; outro cliente nao cancela; cancelar de novo, 409")
    void clientSeesAndCancels() throws Exception {
        String mine = id(ask(a, LocalTime.of(14, 0)));
        mvc.perform(get("/attendances/cut-requests/mine").header("Authorization", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(mine))
                .andExpect(jsonPath("$[0].agenda_requested").value(true));
        mvc.perform(patch("/attendances/cut-requests/{id}/cancel", mine).header("Authorization", b))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/attendances/cut-requests/{id}/cancel", mine).header("Authorization", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(patch("/attendances/cut-requests/{id}/cancel", mine).header("Authorization", a))
                .andExpect(status().isConflict());
        mvc.perform(get("/attendances/cut-requests/mine").header("Authorization", a))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/attendances/cut-requests").header("Authorization", profToken))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @Order(3)
    @DisplayName("aceitar: a previa mostra quem entra; o dia abre, os outros entram, e o recusado no corpo sai recusado")
    void acceptPreviewAndRefuseSome() throws Exception {
        String first = id(ask(a, LocalTime.of(10, 0)));
        String second = id(ask(b, LocalTime.of(11, 0)));
        String third = id(ask(c, LocalTime.of(12, 0)));

        mvc.perform(get("/attendances/cut-requests/{id}/accept-preview", first).header("Authorization", profToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(first))
                .andExpect(jsonPath("$[1].id").value(second))
                .andExpect(jsonPath("$[2].id").value(third));

        mvc.perform(patch("/attendances/cut-requests/{id}/accept", first).header("Authorization", profToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"refuse_ids\":[\"" + third + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(cutRequestRepository.findById(UUID.fromString(second)).orElseThrow().getStatus()).isEqualTo(CutRequestStatus.ACCEPTED);
        assertThat(cutRequestRepository.findById(UUID.fromString(third)).orElseThrow().getStatus()).isEqualTo(CutRequestStatus.REFUSED);
        assertThat(attendanceRepository.findAll().stream().filter(x -> x.getStatus() == AttendanceStatus.INTENTION).count()).isEqualTo(2);
    }

    @Test
    @Order(4)
    @DisplayName("aviso diario: pedido para daqui a 3 dias conta em pending_soon; o nao ver mais fica guardado")
    void dailyReminder() throws Exception {
        target = target.minusDays(1); // DEC-484: o aceite do caso anterior ja liberou o terceiro dia
        id(ask(a, LocalTime.of(16, 0)));
        mvc.perform(get("/professional/me/agenda-reminder").header("Authorization", profToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending_soon").value(1))
                .andExpect(jsonPath("$.next_week_reminder").value(false));
        mvc.perform(put("/professional/me/agenda-reminder/next-week").header("Authorization", profToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_week_reminder_hidden").value(true));
        mvc.perform(get("/professional/me/agenda-reminder").header("Authorization", a))
                .andExpect(status().isForbidden());
    }

    @Test
    @Order(5)
    @DisplayName("liberar dias sem o limite de um mes (DEC-130 substituida)")
    void openBeyondAMonth() throws Exception {
        LocalDate far = BusinessClock.today().plusDays(120);
        mvc.perform(post("/professional/me/hours/open").contentType(MediaType.APPLICATION_JSON).header("Authorization", profToken)
                        .content("{\"dates\":[{\"date\":\"" + far + "\",\"opens\":\"09:00\",\"closes\":\"18:00\"}]}"))
                .andExpect(status().isOk());
    }
}
