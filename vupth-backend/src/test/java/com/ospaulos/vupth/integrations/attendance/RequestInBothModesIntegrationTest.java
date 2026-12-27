package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DEC-484: solicitar ou agendar e a mesma regra para fila e agenda e para so agenda. DEC-485: mudar o horario nao mexe em quem agendou. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestInBothModesIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository cutRequestsToClean;
    @Autowired com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository attendancesToClean;

    private final Faker faker = new Faker();
    private final LocalDate day = BusinessClock.today().plusDays(3);
    private String pro, proId, storeId, serviceId;

    @BeforeEach
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        pro = owner.token();
        proId = owner.id();
        storeId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro, storeId, "Profissional");
        serviceId = TestUserUtils.createServiceItem(mvc, mapper, storeId, pro,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        mvc.perform(json(put("/establishment/" + storeId + "/hours/weekly"), pro, week(null))).andExpect(status().isOk());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder r, String token, String body) {
        return r.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String week(DayOfWeek closed) {
        return "{\"days\":[" + Arrays.stream(DayOfWeek.values()).map(d -> "{\"day\":\"" + d + "\"," + (d == closed
                ? "\"closed\":true}" : "\"closed\":false,\"opens\":\"08:00\",\"closes\":\"20:00\"}")).collect(Collectors.joining(",")) + "]}";
    }

    private void mode(String mode) throws Exception {
        mvc.perform(json(patch("/professional/me/operation-mode"), pro, "{\"mode\":\"" + mode + "\"}")).andExpect(status().isOk());
    }

    private String client() throws Exception {
        return TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
    }

    private ResultActions request(String token, LocalDate date, int hour) throws Exception {
        return mvc.perform(json(post("/attendances/cut-requests"), token, "{\"professionalId\":\"" + proId + "\",\"establishmentId\":\""
                + storeId + "\",\"serviceItemIds\":[\"" + serviceId + "\"],\"desiredTime\":\"" + BusinessClock.at(date, LocalTime.of(hour, 0)) + "\"}"));
    }

    private ResultActions book(String token, LocalDate date, int hour) throws Exception {
        return mvc.perform(json(post("/attendances/intentions"), token, "{\"professionalId\":\"" + proId + "\",\"serviceItemIds\":[\""
                + serviceId + "\"],\"desiredTime\":\"" + BusinessClock.at(date, LocalTime.of(hour, 0)) + "\"}"));
    }

    private ResultActions released(boolean value) throws Exception {
        return mvc.perform(get("/attendances/intentions/professional/" + proId).header("Authorization", pro))
                .andExpect(jsonPath("$.days[3].agenda_released").value(value));
    }

    private static String id(ResultActions created) throws Exception {
        return new JSONObject(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUE", "AGENDA_ONLY"})
    @DisplayName("data nao liberada: solicita; aceita, vira agendamento e a data passa a agendar direto para os outros")
    void acceptedRequestReleasesTheDay(String mode) throws Exception {
        mode(mode);
        released(false);
        book(client(), day, 10).andExpect(status().isUnprocessableEntity());
        String first = client();
        String id = id(request(first, day, 10).andExpect(jsonPath("$.agenda_requested").value(true)));
        mvc.perform(patch("/attendances/cut-requests/" + id + "/accept").header("Authorization", pro))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        mvc.perform(get("/attendances/intentions/client/me").header("Authorization", first))
                .andExpect(status().isOk()).andExpect(jsonPath("$.intentions.length()").value(1));
        released(true);
        book(client(), day, 14).andExpect(status().isCreated());
        request(client(), day, 16).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_RELEASED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUE", "AGENDA_ONLY"})
    @DisplayName("solicitacao recusada ou cancelada: a data continua nao liberada")
    void refusedOrCancelledKeepsTheDayClosed(String mode) throws Exception {
        mode(mode);
        String refused = id(request(client(), day, 10));
        mvc.perform(patch("/attendances/cut-requests/" + refused + "/refuse").header("Authorization", pro)).andExpect(status().isOk());
        released(false);
        String other = client();
        String cancelled = id(request(other, day, 10));
        mvc.perform(patch("/attendances/cut-requests/" + cancelled + "/cancel").header("Authorization", other)).andExpect(status().isOk());
        released(false);
        book(client(), day, 12).andExpect(status().isUnprocessableEntity());
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUE", "AGENDA_ONLY"})
    @DisplayName("semana montada: dia aberto agenda direto e recusa pedido; folga nao recebe nada")
    void weekReleasesAndDayOffRefuses(String mode) throws Exception {
        mode(mode);
        mvc.perform(json(put("/professional/me/hours/weekly"), pro, week(day.getDayOfWeek()))).andExpect(status().isOk());
        request(client(), day, 10).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_OFF"));
        book(client(), day, 10).andExpect(status().isUnprocessableEntity());
        request(client(), day.plusDays(1), 10).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_RELEASED"));
        book(client(), day.plusDays(1), 10).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUE", "AGENDA_ONLY"})
    @DisplayName("DEC-485: data liberada a mao; mudar o horario mantem quem agendou, mesmo fora dele, e so as vagas novas seguem o novo")
    void changingHoursKeepsBookings(String mode) throws Exception {
        mode(mode);
        openDay("09:00", "12:00");
        released(true);
        String early = client();
        String id = id(book(early, day, 9));
        openDay("14:00", "18:00");
        mvc.perform(get("/attendances/intentions/client/me").header("Authorization", early))
                .andExpect(jsonPath("$.intentions.length()").value(1)).andExpect(jsonPath("$.intentions[0].id").value(id));
        book(client(), day, 10).andExpect(status().isUnprocessableEntity());
        book(client(), day, 15).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("loja sem horario: o dia aberto a mao ainda fecha na hora dele (o servico tem de caber)")
    void openedDayClosesEvenWithoutStoreHours() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        pro = owner.token();
        proId = owner.id();
        storeId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro, storeId, "Sem horario");
        serviceId = TestUserUtils.createServiceItem(mvc, mapper, storeId, pro,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        openDay("09:00", "11:15");
        book(client(), day, 11).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROFESSIONAL_AGENDA_FULL"));
        book(client(), day, 10).andExpect(status().isCreated());
    }

    private void openDay(String opens, String closes) throws Exception {
        mvc.perform(json(post("/professional/me/hours/open"), pro, "{\"dates\":[{\"date\":\"" + day + "\",\"opens\":\"" + opens
                + "\",\"closes\":\"" + closes + "\"}]}")).andExpect(status().isOk());
    }

    /** A solicitacao aceita aponta para o atendimento: deixada aqui, ela impede as outras classes de limpar a fila. */
    @org.junit.jupiter.api.AfterEach
    void cleanUp() {
        cutRequestsToClean.deleteAll();
        attendancesToClean.deleteAll();
    }
}
