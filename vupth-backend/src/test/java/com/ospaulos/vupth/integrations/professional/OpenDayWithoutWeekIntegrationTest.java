package com.ospaulos.vupth.integrations.professional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * abrir-dia-sem-semana (Andre, 06/11): abrir o dia nao e disponibilizar a agenda. Sem a semana montada, o profissional abre o dia,
 * o cliente so solicita e o aceite vira o agendamento; com a semana montada, o cliente agenda direto.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenDayWithoutWeekIntegrationTest {

    private static final String OPEN = "\"closed\":false,\"opens\":\"08:00\",\"closes\":\"20:00\"";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired EstablishmentRepository establishmentRepository;

    private final Faker faker = new Faker();

    /** O pedido aceito e os agendamentos nao ficam no banco: a limpeza das outras classes apaga attendance e service_item. */
    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private static String week() {
        return week(OPEN);
    }

    private static String week(String hours) {
        StringBuilder days = new StringBuilder();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (days.length() > 0) days.append(',');
            days.append("{\"day\":\"").append(d).append("\",").append(hours).append('}');
        }
        return "{\"days\":[" + days + "]}";
    }

    @Test
    @DisplayName("sem semana (DEC-484): dia que ele nao abriu, solicitar; dia aberto a mao, agendar direto no horario dele; montou a semana, segue")
    void openDayThenRequestThenWeek() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String token = owner.token();
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, establishmentId, "Prof Sem Semana");
        String itemId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, token,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        String clientToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        mvc.perform(put("/establishment/" + establishmentId + "/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(week())).andExpect(status().isOk());
        LocalDate day = BusinessClock.today().plusDays(3);

        // abre o dia sem a semana; fora do horario da loja continua 422; repetir a padrao precisa da semana
        mvc.perform(post("/professional/me/hours/open").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                        .content("{\"dates\":[{\"date\":\"" + day + "\",\"opens\":\"10:00\",\"closes\":\"13:00\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.exceptions[0].date").value(day.toString()));
        mvc.perform(post("/professional/me/hours/open").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                        .content("{\"dates\":[{\"date\":\"" + day.plusDays(1) + "\",\"opens\":\"06:00\",\"closes\":\"12:00\"}]}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/professional/me/hours/open").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                        .content("{\"repeat_default\":true,\"from\":\"" + day + "\",\"to\":\"" + day.plusDays(2) + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BUSINESS_HOURS_INVALID"));

        // a agenda do profissional e a publica dizem que o dia esta aberto, e liberado
        mvc.perform(get("/professional/me/agenda").param("from", day.toString()).param("to", day.toString())
                        .header("Authorization", token))
                .andExpect(jsonPath("$.days[0].opened_by_me").value(true))
                .andExpect(jsonPath("$.days[0].opens").value("10:00"))
                .andExpect(jsonPath("$.days[0].closes").value("13:00"))
                .andExpect(jsonPath("$.days[0].agenda_released").value(true));
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath("$.days[?(@.date=='" + day + "')].store_open").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + day + "')].agenda_released").value(hasItem(true)));

        // fora do horario que ele abriu (10:00 as 13:00), a loja aberta nao basta
        mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON).header("Authorization", clientToken)
                        .content("{\"professionalId\":\"" + owner.id() + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\""
                                + BusinessClock.at(day, LocalTime.of(15, 0)) + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INTENTION_OUTSIDE_PROFESSIONAL_HOURS"));

        // dia que ele nao abriu: agendar direto nao vale; solicitar vale, e o aceite vira o agendamento
        String when = BusinessClock.at(day.plusDays(2), LocalTime.of(11, 0)).toString();
        String intention = "{\"professionalId\":\"" + owner.id() + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\"" + when + "\"}";
        mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken).content(intention))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INTENTION_OUTSIDE_PROFESSIONAL_HOURS"));
        String created = mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken)
                        .content("{\"professionalId\":\"" + owner.id() + "\",\"establishmentId\":\"" + establishmentId
                                + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\"" + when + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.agenda_requested").value(true))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(patch("/attendances/cut-requests/{id}/accept", new JSONObject(created).getString("id"))
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // montou a semana: a agenda fica disponivel e o dia aberto continua com o horario dele
        mvc.perform(put("/professional/me/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(week())).andExpect(status().isOk());
        mvc.perform(get("/professional/me/agenda").param("from", day.toString()).param("to", day.toString())
                        .header("Authorization", token))
                .andExpect(jsonPath("$.days[0].opens").value("10:00"))
                .andExpect(jsonPath("$.days[0].agenda_released").value(true));
        String next = BusinessClock.at(day.plusDays(1), LocalTime.of(11, 0)).toString();
        mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken)
                        .content("{\"professionalId\":\"" + owner.id() + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\"" + next + "\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("DEC-456: sem semana, a loja aberta hoje libera hoje (agenda direto); amanha segue solicitacao; fechou, hoje volta a nao liberado")
    void storeOpenTodayReleasesToday() throws Exception {
        OffsetDateTime when = OffsetDateTime.now().plusMinutes(10);
        // perto da meia-noite o "hoje + 10 min" cai amanha: o caso nao se aplica
        Assumptions.assumeTrue(BusinessClock.dateAt(when).equals(BusinessClock.today()), "perto da meia-noite");

        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String token = owner.token();
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, establishmentId, "Prof Loja Aberta");
        String itemId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, token,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        String clientToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        // loja 24 h (opens == closes), para o "agora + 10 min" sempre cair dentro
        mvc.perform(put("/establishment/" + establishmentId + "/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(week("\"closed\":false,\"opens\":\"00:00\",\"closes\":\"00:00\"")))
                .andExpect(status().isOk());
        LocalDate today = BusinessClock.today();
        String tomorrow = today.plusDays(1).toString();

        // loja fechada: hoje nao liberado (DEC-302, sem semana)
        setStore(establishmentId, OpenStatus.CLOSED);
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath("$.days[?(@.date=='" + today + "')].agenda_released").value(hasItem(false)));

        // abriu a loja: hoje liberado, na agenda publica e na dele; amanha nao
        setStore(establishmentId, OpenStatus.OPEN);
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath("$.days[?(@.date=='" + today + "')].agenda_released").value(hasItem(true)))
                .andExpect(jsonPath("$.days[?(@.date=='" + tomorrow + "')].agenda_released").value(hasItem(false)));
        mvc.perform(get("/professional/me/agenda").param("from", today.toString()).param("to", today.toString())
                        .header("Authorization", token))
                .andExpect(jsonPath("$.days[0].agenda_released").value(true));

        // agenda direto hoje; amanha, sem a semana, continua 422 (so solicita)
        mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON).header("Authorization", clientToken)
                        .content(intention(owner.id(), itemId, when)))
                .andExpect(status().isCreated());
        mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON).header("Authorization", clientToken)
                        .content(intention(owner.id(), itemId, BusinessClock.at(today.plusDays(1), LocalTime.of(11, 0)))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INTENTION_OUTSIDE_PROFESSIONAL_HOURS"));

        // fechou a loja: hoje volta a nao liberado
        setStore(establishmentId, OpenStatus.CLOSED);
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath("$.days[?(@.date=='" + today + "')].agenda_released").value(hasItem(false)));
    }

    @Test
    @DisplayName("DEC-577: semana montada com hoje fechado; ficou Trabalhando: hoje liberado com o horario da loja, marca direto e nao solicita; Fora: volta a folga")
    void workingOnMyClosedDayReleasesToday() throws Exception {
        OffsetDateTime when = OffsetDateTime.now().plusMinutes(10);
        Assumptions.assumeTrue(BusinessClock.dateAt(when).equals(BusinessClock.today()), "perto da meia-noite");
        LocalDate today = BusinessClock.today();
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String token = owner.token();
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, establishmentId, "Prof Dia Fechado");
        String itemId = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, token,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        String clientToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        String allDay = "\"closed\":false,\"opens\":\"00:00\",\"closes\":\"00:00\"";
        mvc.perform(put("/establishment/" + establishmentId + "/hours/weekly").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(week(allDay))).andExpect(status().isOk());
        mvc.perform(put("/professional/me/hours/weekly").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                .content(week(allDay).replace("\"" + today.getDayOfWeek() + "\"," + allDay,
                        "\"" + today.getDayOfWeek() + "\",\"closed\":true"))).andExpect(status().isOk());
        String day = "$.days[?(@.date=='" + today + "')].";
        String sameWeekday = "$.days[?(@.date=='" + today.plusDays(7) + "')].";

        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath(day + "agenda_released").value(hasItem(false)))
                .andExpect(jsonPath(day + "day_off").value(hasItem(true)));

        workStatus(token, "WORKING");
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath(day + "store_open").value(hasItem(true)))
                .andExpect(jsonPath(day + "agenda_released").value(hasItem(true)))
                .andExpect(jsonPath(day + "day_off").value(hasItem(false)))
                .andExpect(jsonPath(day + "closed").value(hasItem(false)))
                .andExpect(jsonPath(day + "opens").value(hasItem("00:00")))
                .andExpect(jsonPath(day + "closes").value(hasItem("00:00")))
                .andExpect(jsonPath(sameWeekday + "agenda_released").value(hasItem(false)));
        mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON).header("Authorization", clientToken)
                        .content("{\"professionalId\":\"" + owner.id() + "\",\"establishmentId\":\"" + establishmentId
                                + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\"" + when + "\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CUT_REQUEST_DAY_RELEASED"));
        String booked = mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken).content(intention(owner.id(), itemId, when)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        attendanceRepository.deleteById(UUID.fromString(new JSONObject(booked).getString("id")));
        workStatus(token, "OFF");
        mvc.perform(get("/attendances/intentions/professional/{id}", owner.id()))
                .andExpect(jsonPath(day + "agenda_released").value(hasItem(false)))
                .andExpect(jsonPath(day + "day_off").value(hasItem(true)));
    }

    private void workStatus(String token, String status) throws Exception {
        mvc.perform(patch("/professional/me/status").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                .content("{\"status\":\"" + status + "\"}")).andExpect(status().isOk());
    }

    private void setStore(String establishmentId, OpenStatus status) {
        Establishment e = establishmentRepository.findById(UUID.fromString(establishmentId)).orElseThrow();
        e.setOpenStatus(status);
        establishmentRepository.save(e);
    }

    private static String intention(Object professionalId, String itemId, OffsetDateTime when) {
        return "{\"professionalId\":\"" + professionalId + "\",\"serviceItemIds\":[\"" + itemId + "\"],\"desiredTime\":\"" + when + "\"}";
    }
}
