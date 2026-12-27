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
import java.time.LocalTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * solicitar-agendamento (24/10), com a DEC-460 e a DEC-461 (22/12, opcao A, altera a DEC-302): quem montou a semana nao recebe
 * solicitacao: o dia liberado o cliente marca direto (422 CUT_REQUEST_DAY_RELEASED) e o dia fechado na semana e folga
 * (422 CUT_REQUEST_DAY_OFF). "Solicitar" fica para quem nao montou a semana: aceitar vira o agendamento e os outros pedidos
 * do dia entram juntos; montar a semana faz o pedido do dia que abriu vencer.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScheduleRequestIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired AttendanceRepository attendanceRepository;

    private final Faker faker = new Faker();
    private static final String OPEN = "\"closed\":false,\"opens\":\"08:00\",\"closes\":\"20:00\"";

    /** A: montou a semana, com o dia do alvo fechado. B: nao montou a semana (so a loja tem horario). */
    private Prof a, b;
    private String clientToken, otherClientToken;
    private LocalDate target; // o dia da semana que A fechou

    private record Prof(String token, String id, String establishmentId, String serviceItemId) {}

    private static String week(DayOfWeek closedDay) {
        StringBuilder days = new StringBuilder();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (days.length() > 0) days.append(',');
            days.append("{\"day\":\"").append(d).append("\",").append(d == closedDay ? "\"closed\":true" : OPEN).append('}');
        }
        return "{\"days\":[" + days + "]}";
    }

    private Prof prof(String name) throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), establishmentId, name);
        String item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, owner.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        mvc.perform(put("/establishment/" + establishmentId + "/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", owner.token()).content(week(null))).andExpect(status().isOk());
        return new Prof(owner.token(), owner.id(), establishmentId, item);
    }

    @BeforeAll
    void setup() throws Exception {
        target = BusinessClock.today().plusDays(3);
        a = prof("Prof Semana");
        mvc.perform(put("/professional/me/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", a.token()).content(week(target.getDayOfWeek()))).andExpect(status().isOk());
        b = prof("Prof Sem Semana");
        clientToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        otherClientToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
    }

    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private org.springframework.test.web.servlet.ResultActions ask(Prof p, String token, LocalDate day, int hour) throws Exception {
        String when = BusinessClock.at(day, LocalTime.of(hour, 0)).toString();
        String body = "{\"professionalId\":\"" + p.id() + "\",\"establishmentId\":\"" + p.establishmentId()
                + "\",\"serviceItemIds\":[\"" + p.serviceItemId() + "\"],\"desiredTime\":\"" + when + "\"}";
        return mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(body));
    }

    private String request(Prof p, String token, LocalDate day, int hour) throws Exception {
        MvcResult r = ask(p, token, day, hour).andExpect(status().isCreated()).andReturn();
        return new JSONObject(r.getResponse().getContentAsString()).getString("id");
    }

    @Test
    @Order(0)
    @DisplayName("agenda publica de A: a folga vem closed, store_open, nao liberada e day_off; o dia seguinte, liberado e sem folga")
    void publicAgendaTellsTheDayOff() throws Exception {
        mvc.perform(get("/attendances/intentions/professional/{id}", a.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].closed").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].store_open").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].agenda_released").value(hasItem(false)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].day_off").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target.plusDays(1) + "')].agenda_released").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target.plusDays(1) + "')].day_off").value(hasItem(false)));
        // B nao montou a semana: nao tem folga, e o dia futuro nao esta liberado (o Client mostra Solicitar)
        mvc.perform(get("/attendances/intentions/professional/{id}", b.id()))
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].agenda_released").value(hasItem(false)))
                .andExpect(jsonPath("$.days[?(@.date=='" + target + "')].day_off").value(hasItem(false)));
    }

    @Test
    @Order(1)
    @DisplayName("A (semana montada): pedir na folga da 422 CUT_REQUEST_DAY_OFF; no dia liberado, 422 CUT_REQUEST_DAY_RELEASED")
    void weekOwnerReceivesNoRequest() throws Exception {
        ask(a, clientToken, target, 10)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_OFF"));
        ask(a, clientToken, target.plusDays(1), 10)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_RELEASED"));
        assertThat(cutRequestRepository.count()).isZero();
    }

    @Test
    @Order(2)
    @DisplayName("B (sem semana): o pedido nasce agenda_requested e aparece na lista do profissional")
    void requestWithoutWeek() throws Exception {
        String id = request(b, clientToken, target, 10);
        mvc.perform(get("/attendances/cut-requests").header("Authorization", b.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + id + "')].agenda_requested").value(hasItem(true)));
    }

    @Test
    @Order(3)
    @DisplayName("B: aceitar vira o agendamento (INTENTION) e os outros pedidos desse dia entram juntos (DEC-302)")
    void acceptTurnsIntoBooking() throws Exception {
        String first = request(b, clientToken, target, 10);
        String second = request(b, otherClientToken, target, 15);

        MvcResult accepted = mvc.perform(patch("/attendances/cut-requests/{id}/accept", first).header("Authorization", b.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andReturn();

        UUID attendanceId = UUID.fromString(new JSONObject(accepted.getResponse().getContentAsString())
                .getString("resulting_attendance_id"));
        assertThat(attendanceRepository.findById(attendanceId).orElseThrow().getStatus()).isEqualTo(AttendanceStatus.INTENTION);
        assertThat(cutRequestRepository.findById(UUID.fromString(second)).orElseThrow().getStatus())
                .isEqualTo(CutRequestStatus.ACCEPTED);
    }

    @Test
    @Order(4)
    @DisplayName("A abre a folga a mao: o dia vira liberado e segue sem solicitacao (422 CUT_REQUEST_DAY_RELEASED, DEC-460)")
    void openedByHandIsReleased() throws Exception {
        mvc.perform(post("/professional/me/hours/open").contentType(MediaType.APPLICATION_JSON).header("Authorization", a.token())
                        .content("{\"dates\":[{\"date\":\"" + target + "\",\"opens\":\"09:00\",\"closes\":\"18:00\"}]}"))
                .andExpect(status().isOk());
        ask(a, clientToken, target, 10)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_RELEASED"));
    }

    @Test
    @Order(5)
    @DisplayName("B monta a semana sem aceitar: o pedido do dia que abriu vence e o cliente agenda direto")
    void buildingTheWeekExpiresTheRequest() throws Exception {
        // o dia seguinte ao alvo: o aceite do terceiro caso ja liberou o alvo para B (DEC-484)
        String id = request(b, clientToken, target.plusDays(1), 11);
        assertThat(cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().isAgendaRequested()).isTrue();

        mvc.perform(put("/professional/me/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", b.token()).content(week(null))).andExpect(status().isOk());

        assertThat(cutRequestRepository.findById(UUID.fromString(id)).orElseThrow().getStatus())
                .isEqualTo(CutRequestStatus.EXPIRED);
    }
}
