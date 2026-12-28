package com.ospaulos.vupth.integrations.professional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.WeekdayHours;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Abrir a loja num dia fechado, so por hoje, com o horario e as refeicoes do dia (DEC-473/476). */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenTodayIntegrationTest {

    private static final String TODAY = "/professional/me/hours/today";
    /** Ate 23:59 para o dia nao "ja ter fechado" a hora nenhuma da bateria. */
    private static final String HOURS = "\"opens\":\"00:00\",\"closes\":\"23:59\"";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired ProfessionalIntervalRepository intervalRepository;
    @Autowired TransactionTemplate tx;
    @Autowired com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository cutRequests;

    private final Faker faker = new Faker();
    private final LocalDate today = BusinessClock.today();
    private String owner, ownerId, storeId;

    /** O pedido aceito aponta para o atendimento: sem isto, a classe seguinte nao consegue limpar os atendimentos. */
    @org.junit.jupiter.api.AfterEach
    void clearRequests() {
        cutRequests.deleteAll();
    }

    @BeforeEach
    void setup() throws Exception {
        var o = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        owner = o.token();
        ownerId = o.id();
        storeId = professionalWithStore(owner);
        week(storeId, today.getDayOfWeek());
        ownWeek(ownerId, today.getDayOfWeek());
    }

    private String professionalWithStore(String token) throws Exception {
        String store = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, store, "Profissional");
        TestUserUtils.createServiceItem(mvc, mapper, store, token, ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        return store;
    }

    private static BusinessHours weekClosedOn(DayOfWeek closed) {
        return BusinessHours.weekly(Arrays.stream(DayOfWeek.values()).map(d -> new WeekdayHours(d,
                d == closed ? DayHours.closedDay() : DayHours.open(LocalTime.of(9, 0), LocalTime.of(18, 0)))).toList());
    }

    private void week(String store, DayOfWeek closed) {
        tx.executeWithoutResult(t -> {
            var e = establishmentRepository.findById(UUID.fromString(store)).orElseThrow();
            e.applyBusinessHours(weekClosedOn(closed));
            establishmentRepository.save(e);
        });
    }

    private void ownWeek(String professional, DayOfWeek closed) {
        tx.executeWithoutResult(t -> {
            var p = professionalRepository.findById(UUID.fromString(professional)).orElseThrow();
            p.applyWorkingHours(weekClosedOn(closed));
            professionalRepository.save(p);
        });
    }

    private ResultActions open(String token, String body) throws Exception {
        return mvc.perform(post(TODAY).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{" + body + "}"));
    }

    private void storeIs(String status) throws Exception {
        tx.executeWithoutResult(t -> org.assertj.core.api.Assertions.assertThat(establishmentRepository
                .findById(UUID.fromString(storeId)).orElseThrow().getOpenStatus().name()).isEqualTo(status));
    }

    @Test
    @DisplayName("fila e agenda: abre a loja, a fila e a agenda so hoje; a semana nao muda; as refeicoes sao as de hoje")
    void opensClosedDay() throws Exception {
        mvc.perform(get(TODAY).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.closed_today").value(true))
                .andExpect(jsonPath("$.agenda_released").value(false))
                .andExpect(jsonPath("$.last_hours.opens").value(org.hamcrest.Matchers.startsWith("09:00")))
                .andExpect(jsonPath("$.last_lunch.start").value(org.hamcrest.Matchers.startsWith("12:00")));

        open(owner, HOURS + ",\"lunch\":{\"start\":\"13:00\",\"end\":\"13:30\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.closed_today").value(false))
                .andExpect(jsonPath("$.work_status").value("WORKING"))
                .andExpect(jsonPath("$.accepting_new").value(true))
                .andExpect(jsonPath("$.agenda_released").value(true))
                .andExpect(jsonPath("$.closes_today").value(org.hamcrest.Matchers.startsWith("23:59")))
                .andExpect(jsonPath("$.last_hours.closes").value(org.hamcrest.Matchers.startsWith("23:59")))
                .andExpect(jsonPath("$.last_lunch.start").value(org.hamcrest.Matchers.startsWith("13:00")))
                .andExpect(jsonPath("$.last_lunch.end").value(org.hamcrest.Matchers.startsWith("13:30")));
        mvc.perform(get("/professional/me").header("Authorization", owner))
                .andExpect(jsonPath("$.closes_today").value(org.hamcrest.Matchers.startsWith("23:59")));
        storeIs("OPEN");
        // DEC-577 e 581: hoje liberado no horario pedido; o mesmo dia da semana que vem segue folga
        String sameWeekday = "$.days[?(@.date=='" + today.plusDays(7) + "')].";
        mvc.perform(get("/attendances/intentions/professional/{id}", ownerId))
                .andExpect(jsonPath("$.days[0].agenda_released").value(true))
                .andExpect(jsonPath("$.days[0].closes").value(org.hamcrest.Matchers.startsWith("23:59")))
                .andExpect(jsonPath(sameWeekday + "agenda_released").value(org.hamcrest.Matchers.hasItem(false)))
                .andExpect(jsonPath(sameWeekday + "day_off").value(org.hamcrest.Matchers.hasItem(true)));
        tx.executeWithoutResult(t -> {
            var store = establishmentRepository.findById(UUID.fromString(storeId)).orElseThrow().getBusinessHours();
            org.assertj.core.api.Assertions.assertThat(store.onWeekday(today.getDayOfWeek()).closed()).isTrue();
            org.assertj.core.api.Assertions.assertThat(store.on(today).closed()).isFalse();
            // as recorrentes (almoco 12h, jantar 18h) nao valem hoje; amanha seguem
            org.assertj.core.api.Assertions.assertThat(intervalRepository.findByProfessional_Id(UUID.fromString(ownerId)))
                    .filteredOn(i -> i.getFixedStartTime() != null).isNotEmpty()
                    .allMatch(i -> i.isSkippedOn(today) && !i.isSkippedOn(today.plusDays(1)));
        });
    }

    @Test
    @DisplayName("abrir de novo no mesmo dia troca as refeicoes de hoje, sem duplicar; refeicao igual a recorrente volta a valer")
    void reopeningReplacesMeals() throws Exception {
        open(owner, HOURS + ",\"lunch\":{\"start\":\"13:00\",\"end\":\"13:30\"}").andExpect(status().isOk());
        open(owner, HOURS + ",\"lunch\":{\"start\":\"12:00\",\"end\":\"13:00\"},\"dinner\":{\"start\":\"19:00\",\"end\":\"19:30\"}")
                .andExpect(status().isOk());
        tx.executeWithoutResult(t -> {
            var all = intervalRepository.findByProfessional_Id(UUID.fromString(ownerId));
            org.assertj.core.api.Assertions.assertThat(all).filteredOn(i -> i.getFixedStartTime() == null)
                    .extracting(i -> i.getDescription()).containsExactly("Jantar");
            org.assertj.core.api.Assertions.assertThat(all)
                    .filteredOn(i -> LocalTime.of(12, 0).equals(i.getFixedStartTime())).noneMatch(i -> i.isSkippedOn(today));
        });
    }

    @Test
    @DisplayName("18:00 as 02:00: fecha amanha; a refeicao da madrugada cai no dia seguinte")
    void closesAfterMidnight() throws Exception {
        open(owner, "\"opens\":\"18:00\",\"closes\":\"02:00\",\"dinner\":{\"start\":\"00:30\",\"end\":\"01:00\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closes_today").value(org.hamcrest.Matchers.startsWith("02:00")));
        storeIs("OPEN");
        tx.executeWithoutResult(t -> org.assertj.core.api.Assertions
                .assertThat(intervalRepository.findByProfessional_Id(UUID.fromString(ownerId)))
                .filteredOn(i -> i.getStartTime() != null).singleElement()
                .satisfies(i -> org.assertj.core.api.Assertions.assertThat(BusinessClock.dateAt(i.getStartTime()))
                        .isEqualTo(today.plusDays(1))));
    }

    @Test
    @DisplayName("so agenda: abre a agenda de hoje e nao abre a fila")
    void agendaOnly() throws Exception {
        mvc.perform(patch("/professional/me/operation-mode").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"AGENDA_ONLY\"}")).andExpect(status().isOk());
        open(owner, HOURS).andExpect(status().isOk())
                .andExpect(jsonPath("$.operation_mode").value("AGENDA_ONLY"))
                .andExpect(jsonPath("$.accepting_new").value(false))
                .andExpect(jsonPath("$.agenda_released").value(true));
    }

    @Test
    @DisplayName("DEC-159: o profissional que nao e o dono tambem abre a loja no dia fechado")
    void nonOwnerOpensTheStore() throws Exception {
        var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        professionalWithStore(other.token());
        tx.executeWithoutResult(t -> {
            var p = professionalRepository.findById(UUID.fromString(other.id())).orElseThrow();
            p.setEstablishment(establishmentRepository.findById(UUID.fromString(storeId)).orElseThrow());
            professionalRepository.save(p);
        });
        open(other.token(), HOURS).andExpect(status().isOk()).andExpect(jsonPath("$.work_status").value("WORKING"));
        storeIs("OPEN");
    }

    @Test
    @DisplayName("dia em que a loja abre: horario maior que o dela segue recusado (422) e nada e gravado")
    void openStoreDayKeepsItsLimits() throws Exception {
        week(storeId, today.plusDays(1).getDayOfWeek());
        open(owner, HOURS).andExpect(status().isUnprocessableEntity());
        mvc.perform(get(TODAY).header("Authorization", owner))
                .andExpect(jsonPath("$.closed_today").value(true)).andExpect(jsonPath("$.work_status").value("OFF"));
    }

    @Test
    @DisplayName("entradas invalidas: 422; sem login 401; cliente 403")
    void rejects() throws Exception {
        open(owner, "\"opens\":\"09:00\"").andExpect(status().isUnprocessableEntity());
        open(owner, "\"opens\":\"10:00\",\"closes\":\"23:59\",\"lunch\":{\"start\":\"09:00\",\"end\":\"09:30\"}")
                .andExpect(status().isUnprocessableEntity());
        open(owner, HOURS + ",\"lunch\":{\"start\":\"12:00\",\"end\":\"12:00\"}").andExpect(status().isUnprocessableEntity());
        open(owner, HOURS + ",\"lunch\":{\"start\":\"12:00\",\"end\":\"13:00\"},\"dinner\":{\"start\":\"12:30\",\"end\":\"13:30\"}")
                .andExpect(status().isUnprocessableEntity());
        tx.executeWithoutResult(t -> org.assertj.core.api.Assertions.assertThat(establishmentRepository
                .findById(UUID.fromString(storeId)).orElseThrow().isOpenNow()).isFalse());
        mvc.perform(get(TODAY)).andExpect(status().isUnauthorized());
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(get(TODAY).header("Authorization", client.token())).andExpect(status().isForbidden());
    }

    private ResultActions toggle(String token, String body) throws Exception {
        return mvc.perform(patch(TODAY).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void switchToAgendaOnly() throws Exception {
        mvc.perform(patch("/professional/me/operation-mode").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"AGENDA_ONLY\"}")).andExpect(status().isOk());
    }

    private ResultActions queue(boolean value) throws Exception {
        return mvc.perform(patch("/professional/me/accepting-new").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":" + value + "}")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("fila e agenda (DEC-585): fechar a fila fecha a agenda de hoje para clientes novos; reabrir libera; o toggle da agenda da 409")
    void queueToggleClosesTodaysAgenda() throws Exception {
        open(owner, HOURS).andExpect(status().isOk()).andExpect(jsonPath("$.agenda_released").value(true));
        toggle(owner, "{\"agenda_released\":false}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_TOGGLE_WITH_QUEUE"));

        queue(false);
        mvc.perform(get(TODAY).header("Authorization", owner)).andExpect(jsonPath("$.agenda_released").value(false))
                .andExpect(jsonPath("$.agenda_closed_today").value(true));
        mvc.perform(get("/attendances/intentions/professional/{id}", ownerId))
                .andExpect(jsonPath("$.days[0].agenda_released").value(false))
                .andExpect(jsonPath("$.days[1].agenda_released").value(true));

        mvc.perform(patch("/professional/me/status").header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"WORKING\"}")).andExpect(status().isOk());
        queue(true);
        mvc.perform(get(TODAY).header("Authorization", owner)).andExpect(jsonPath("$.agenda_released").value(true));
    }

    private ResultActions book(String client, String service, java.time.OffsetDateTime when) throws Exception {
        return mvc.perform(post("/attendances/intentions").header("Authorization", client).contentType(MediaType.APPLICATION_JSON)
                .content("{\"professionalId\":\"" + ownerId + "\",\"serviceItemIds\":[\"" + service + "\"],\"desiredTime\":\"" + when + "\"}"));
    }

    /** O proximo dia, 10h: o relogio da bateria nao deixa um horario certo de hoje. O toggle e posto nesse dia, direto no banco. */
    private void closeAgendaOn(LocalDate date) {
        tx.executeWithoutResult(t -> {
            var p = professionalRepository.findById(UUID.fromString(ownerId)).orElseThrow();
            p.setAgendaClosedOn(date);
            professionalRepository.save(p);
        });
    }

    @Test
    @DisplayName("toggle Agenda liberada: fecha so hoje, sem mudar o horario; ligar ou abrir hoje de novo libera (DEC-583)")
    void toggleClosesOnlyToday() throws Exception {
        switchToAgendaOnly();
        open(owner, HOURS).andExpect(status().isOk()).andExpect(jsonPath("$.agenda_released").value(true));

        toggle(owner, "{\"agenda_released\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.agenda_released").value(false))
                .andExpect(jsonPath("$.agenda_closed_today").value(true))
                .andExpect(jsonPath("$.work_status").value("WORKING"))
                .andExpect(jsonPath("$.accepting_new").value(false)); // o campo da fila nao muda
        mvc.perform(get("/attendances/intentions/professional/{id}", ownerId))
                .andExpect(jsonPath("$.days[0].agenda_released").value(false))
                .andExpect(jsonPath("$.days[0].closed").value(false))
                .andExpect(jsonPath("$.days[0].day_off").value(false))
                .andExpect(jsonPath("$.days[1].agenda_released").value(true));

        toggle(owner, "{\"agenda_released\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.agenda_released").value(true)).andExpect(jsonPath("$.agenda_closed_today").value(false));
        toggle(owner, "{\"agenda_released\":false}").andExpect(status().isOk());
        open(owner, HOURS).andExpect(status().isOk()).andExpect(jsonPath("$.agenda_released").value(true));

        toggle(owner, "{}").andExpect(status().isUnprocessableEntity());
        toggle(TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token(), "{\"agenda_released\":false}")
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("ligar o toggle num dia fechado nao abre o dia: para isso existe abrir hoje")
    void toggleDoesNotOpenClosedDay() throws Exception {
        switchToAgendaOnly();
        toggle(owner, "{\"agenda_released\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.agenda_released").value(false)).andExpect(jsonPath("$.closed_today").value(true));
    }

    @Test
    @DisplayName("dia fechado no toggle: cliente novo recebe 409 e solicita; quem ja agendou muda o horario; o aceite nao religa o dia")
    void closedDayOnlyForNewClients() throws Exception {
        String service = TestUserUtils.createServiceItem(mvc, mapper, storeId, owner, ServiceItemType.CORTE_MAQUINA, "Barba",
                BigDecimal.valueOf(20)).id();
        LocalDate day = today.plusDays(1);
        String booked = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        String fresh = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        String mine = new org.json.JSONObject(book(booked, service, BusinessClock.at(day, LocalTime.of(10, 0)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        closeAgendaOn(day);

        book(fresh, service, BusinessClock.at(day, LocalTime.of(14, 0))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_NOT_ACCEPTING_NEW"));
        mvc.perform(patch("/attendances/intentions/{id}", mine).header("Authorization", booked)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"desiredTime\":\"" + BusinessClock.at(day, LocalTime.of(11, 0)) + "\"}"))
                .andExpect(status().isOk());

        String request = new org.json.JSONObject(mvc.perform(post("/attendances/cut-requests").header("Authorization", fresh)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"professionalId\":\"" + ownerId + "\",\"establishmentId\":\"" + storeId
                                + "\",\"serviceItemIds\":[\"" + service + "\"],\"desiredTime\":\""
                                + BusinessClock.at(day, LocalTime.of(14, 0)) + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.agenda_requested").value(true))
                .andReturn().getResponse().getContentAsString()).getString("id");
        mvc.perform(patch("/attendances/cut-requests/{id}/accept", request).header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        tx.executeWithoutResult(t -> {
            var p = professionalRepository.findById(UUID.fromString(ownerId)).orElseThrow();
            org.assertj.core.api.Assertions.assertThat(p.isAgendaReleasedOn(day)).isFalse();
            org.assertj.core.api.Assertions.assertThat(p.getWorkingHours().hasExceptionOn(day)).isFalse();
        });
    }

    @Test
    @DisplayName("DEC-487: o dono abre o dia sem atender: a loja ganha o horario de hoje, segue fechada ate alguem trabalhar, e a semana nao muda")
    void ownerOpensTheDayWithoutAttending() throws Exception {
        String url = "/establishment/" + storeId + "/hours/today";
        mvc.perform(get(url).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.closed_today").value(true))
                .andExpect(jsonPath("$.last_hours.opens").value(org.hamcrest.Matchers.startsWith("09:00")))
                .andExpect(jsonPath("$.last_hours.closes").value(org.hamcrest.Matchers.startsWith("18:00")));
        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{" + HOURS + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closed_today").value(false))
                .andExpect(jsonPath("$.hours.closes").value(org.hamcrest.Matchers.startsWith("23:59")))
                .andExpect(jsonPath("$.open_status").value("CLOSED"));
        // ninguem foi posto para trabalhar, e o dia da semana continua fechado
        mvc.perform(get("/professional/me").header("Authorization", owner)).andExpect(jsonPath("$.work_status").value("OFF"));
        mvc.perform(get("/establishment/" + storeId + "/hours"))
                .andExpect(jsonPath("$.weekly[?(@.day=='" + today.getDayOfWeek() + "')].closed").value(org.hamcrest.Matchers.hasItem(true)));
        // o profissional comeca o dia dele: a loja abre
        mvc.perform(post(TODAY).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{" + HOURS + "}"))
                .andExpect(status().isOk());
        mvc.perform(get(url).header("Authorization", owner)).andExpect(jsonPath("$.open_status").value("OPEN"));
    }

    @Test
    @DisplayName("DEC-487: vira a meia-noite, 200; sem token 401; dono de outra loja 404; quem nao e dono 403; sem fechamento 422")
    void ownerOpensTheDayRules() throws Exception {
        String url = "/establishment/" + storeId + "/hours/today";
        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"opens\":\"18:00\",\"closes\":\"02:00\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.hours.closes").value(org.hamcrest.Matchers.startsWith("02:00")));
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(get(url).header("Authorization", other.token())).andExpect(status().isForbidden());
        TestUserUtils.becomeOwner(mvc, mapper, faker, other.token());
        mvc.perform(post(url).header("Authorization", other.token()).contentType(MediaType.APPLICATION_JSON).content("{" + HOURS + "}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{\"opens\":\"09:00\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    @DisplayName("DEC-487: hoje e o dia da loja, no fuso dela, mesmo quando em Brasilia e outro dia")
    void ownerTodayFollowsTheStoreZone() throws Exception {
        // 17h a frente de Brasilia, ou 9h atras: uma das duas esta sempre em outro dia
        String zone = BusinessClock.nowTime().getHour() >= 7 ? "Etc/GMT-14" : "Etc/GMT+12";
        LocalDate there = BusinessClock.today(java.time.ZoneId.of(zone));
        org.assertj.core.api.Assertions.assertThat(there).isNotEqualTo(BusinessClock.today());
        tx.executeWithoutResult(t -> {
            var store = establishmentRepository.findById(UUID.fromString(storeId)).orElseThrow();
            store.setTimeZone(zone);
            establishmentRepository.save(store);
        });
        String url = "/establishment/" + storeId + "/hours/today";
        mvc.perform(post(url).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{" + HOURS + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.date").value(there.toString()));
        tx.executeWithoutResult(t -> org.assertj.core.api.Assertions.assertThat(establishmentRepository
                .findById(UUID.fromString(storeId)).orElseThrow().getBusinessHours().hasExceptionOn(there)).isTrue());
    }
}
