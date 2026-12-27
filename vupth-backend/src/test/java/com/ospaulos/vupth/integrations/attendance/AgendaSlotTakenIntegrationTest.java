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
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** DEC-475 e DEC-492: horario colado no fim do anterior entra; horario que invade outro e recusado, sem empurrar. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AgendaSlotTakenIntegrationTest {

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
        mvc.perform(json(put("/professional/me/hours/weekly"), pro, week(null))).andExpect(status().isOk());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder r, String token, String body) {
        return r.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String week(DayOfWeek closed) {
        return "{\"days\":[" + Arrays.stream(DayOfWeek.values()).map(d -> "{\"day\":\"" + d + "\"," + (d == closed
                ? "\"closed\":true}" : "\"closed\":false,\"opens\":\"08:00\",\"closes\":\"20:00\"}")).collect(Collectors.joining(",")) + "]}";
    }

    private String client() throws Exception {
        return TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
    }

    private ResultActions book(String token, int hour, int minute) throws Exception {
        return mvc.perform(json(post("/attendances/intentions"), token, "{\"professionalId\":\"" + proId + "\",\"serviceItemIds\":[\""
                + serviceId + "\"],\"desiredTime\":\"" + BusinessClock.at(day, LocalTime.of(hour, minute)) + "\"}"));
    }

    private static String id(ResultActions created) throws Exception {
        return new JSONObject(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private void refused(ResultActions result) throws Exception {
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AGENDA_SLOT_TAKEN"))
                .andExpect(jsonPath("$.message").value("Este horário acabou de ser ocupado. Escolha outro."));
    }

    @Test
    @DisplayName("09:20-09:50 marcado: 09:50 e 10:20 entram, colados; 1 min dentro, por cima ou por baixo, e recusado")
    void backToBackFitsAndOneMinuteInsideIsRefused() throws Exception {
        id(book(client(), 9, 20));
        refused(book(client(), 9, 49));
        refused(book(client(), 9, 20));
        refused(book(client(), 8, 51));
        id(book(client(), 8, 50));
        id(book(client(), 9, 50));
        id(book(client(), 10, 20));
        refused(book(client(), 10, 0)); // entre dois marcados, sem vao
        id(book(client(), 10, 50));
    }

    @Test
    @DisplayName("vao entre dois marcados: o servico que cabe inteiro entra; o que passa 1 min do vao, nao")
    void gapBetweenTwo() throws Exception {
        id(book(client(), 9, 0));
        id(book(client(), 10, 0));
        refused(book(client(), 9, 31));
        id(book(client(), 9, 30));
    }

    @Test
    @DisplayName("contra o que o profissional marcou, tambem 409; e o horario do cliente e o que ele tocou")
    void professionalBookingAlsoBlocks() throws Exception {
        mvc.perform(json(post("/attendances/intentions/professional/me"), pro, "{\"client_name\":\"Maria\",\"serviceItemIds\":[\""
                + serviceId + "\"],\"desiredTime\":\"" + BusinessClock.at(day, LocalTime.of(11, 0)) + "\"}")).andExpect(status().isCreated());
        refused(book(client(), 11, 10));
        String body = book(client(), 11, 30).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(java.time.OffsetDateTime.parse(new JSONObject(body).getString("estimatedStartTime")).toInstant())
                .isEqualTo(BusinessClock.at(day, LocalTime.of(11, 30)).toInstant());
    }

    @Test
    @DisplayName("remarcar para horario de outro: 409 e o agendamento fica onde estava; remarcar por cima do proprio, 200")
    void rescheduleOverAnother() throws Exception {
        id(book(client(), 9, 0));
        String mine = client();
        String id = id(book(mine, 10, 0));
        refused(move(mine, id, 9, 15));
        move(mine, id, 10, 10).andExpect(status().isOk());
        id(book(client(), 9, 30));
    }

    private ResultActions move(String token, String id, int hour, int minute) throws Exception {
        return mvc.perform(json(patch("/attendances/intentions/" + id), token,
                "{\"desiredTime\":\"" + BusinessClock.at(day, LocalTime.of(hour, minute)) + "\"}"));
    }

    @Test
    @DisplayName("dois clientes no mesmo instante, 5 vezes: um 201 e um 409")
    void twoAtTheSameTime() throws Exception {
        String a = client();
        String b = client();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int slot : new int[]{9, 10, 11, 15, 16}) { // fora do almoco
                Callable<Integer> first = () -> book(a, slot, 0).andReturn().getResponse().getStatus();
                Callable<Integer> second = () -> book(b, slot, 0).andReturn().getResponse().getStatus();
                List<Integer> statuses = new java.util.ArrayList<>();
                for (Future<Integer> f : pool.invokeAll(List.of(first, second))) {
                    statuses.add(f.get());
                }
                assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** A solicitacao aceita aponta para o atendimento: deixada aqui, ela impede as outras classes de limpar a fila. */
    @org.junit.jupiter.api.AfterEach
    void cleanUp() {
        cutRequestsToClean.deleteAll();
        attendancesToClean.deleteAll();
    }
}
