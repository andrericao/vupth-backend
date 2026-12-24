package com.ospaulos.vupth.integrations.establishment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.service.AutoCloseService;
import com.ospaulos.vupth.domain.establishment.service.EstablishmentAutoCloseScheduler;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * loja-nao-dorme-aberta (DEC-474): cada caso aqui e uma loja que amanhecia aberta. O caminho comum (fila aberta,
 * carencia, OFF) esta em {@link AutoCloseAtNightIntegrationTest}.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StoreNeverSleepsOpenIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired ProfessionalIntervalRepository intervalRepository;
    @Autowired AutoCloseService autoCloseService;
    @Autowired EstablishmentAutoCloseScheduler scheduler;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    private String token, storeId;
    private UUID professionalId;
    private UUID serviceId;

    @BeforeEach
    void store() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        token = owner.token();
        professionalId = UUID.fromString(owner.id());
        storeId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, storeId, "Dono Profissional");
        intervalRepository.deleteAll(intervalRepository.findByProfessional_Id(professionalId));
        serviceId = UUID.fromString(TestUserUtils.createServiceItem(mvc, mapper, storeId, token,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id());
    }

    @AfterEach
    void restore() {
        horizonHours(6);
        // ninguem em expediente sobra para as outras classes, que dividem o banco
        tx.executeWithoutResult(ignored -> {
            Professional p = professional();
            p.resetOperational();
            professionalRepository.save(p);
        });
    }

    private void patchMe(String path, String body) throws Exception {
        mvc.perform(patch("/professional/me/" + path).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private Professional professional() {
        return professionalRepository.findById(professionalId).orElseThrow();
    }

    private void horizonHours(long hours) {
        ReflectionTestUtils.setField(AopTestUtils.<Object>getUltimateTargetObject(autoCloseService),
                "afterCloseHorizonHours", hours);
    }

    /** O horario de HOJE da loja acabou ha 5 minutos (sem virar a meia-noite). */
    private void closedFiveMinutesAgo() {
        LocalTime closes = BusinessClock.nowTime().minusMinutes(5).withSecond(0).withNano(0);
        Assumptions.assumeTrue(closes.isAfter(LocalTime.MIDNIGHT) && closes.isBefore(LocalTime.of(23, 54)),
                "nos primeiros minutos do dia o fechamento cairia ontem");
        tx.executeWithoutResult(ignored -> {
            var store = establishmentRepository.findById(UUID.fromString(storeId)).orElseThrow();
            store.applyBusinessHours(store.getBusinessHours().withOpenDay(
                    BusinessClock.today(), DayHours.open(LocalTime.MIDNIGHT, closes), BusinessClock.today()));
            establishmentRepository.save(store);
        });
    }

    private void shiftStartedHoursAgo(int hours) {
        assertThat(jdbc.update("update professional_shift set started_at = now() - make_interval(hours => ?) "
                + "where professional_id = ? and ended_at is null", hours, professionalId)).isEqualTo(1);
    }

    private boolean prompted() {
        return autoCloseService.promptDueClosings().stream().anyMatch(p -> p.professionalId().equals(professionalId));
    }

    private void graceExpires() {
        tx.executeWithoutResult(ignored -> {
            Professional p = professional();
            assertThat(p.getClosingGraceUntil()).as("carencia armada").isNotNull();
            p.setClosingGraceUntil(OffsetDateTime.now().minusMinutes(1));
            professionalRepository.save(p);
        });
        autoCloseService.applyDueGraces();
    }

    private void assertStore(String openStatus) throws Exception {
        mvc.perform(get("/establishment/id/{id}", storeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open_status").value(openStatus));
    }

    private void assertClosesByItself() throws Exception {
        assertStore("OPEN");
        assertThat(prompted()).as("aviso de fechamento").isTrue();
        assertThat(prompted()).as("um aviso so").isFalse();
        graceExpires();
        assertThat(professional().getWorkStatus()).isEqualTo(ProfessionalStatus.OFF);
        assertStore("CLOSED");
    }

    @Test
    @DisplayName("quem foi para Trabalhando e nunca abriu a fila: a loja fecha sozinha")
    void queueNeverOpened() throws Exception {
        patchMe("status", "{\"status\":\"WORKING\"}");
        assertThat(professional().getAcceptingNew()).as("nasce com a fila fechada").isFalse();
        closedFiveMinutesAgo();

        assertClosesByItself();
    }

    @Test
    @DisplayName("so agenda (AGENDA_ONLY): a loja fecha sozinha")
    void agendaOnly() throws Exception {
        patchMe("operation-mode", "{\"mode\":\"AGENDA_ONLY\"}");
        patchMe("status", "{\"status\":\"WORKING\"}");
        closedFiveMinutesAgo();

        assertClosesByItself();
    }

    @Test
    @DisplayName("vale a hora de fechar que o profissional determinou para hoje, mesmo com a loja aberta")
    void professionalOwnClosing_winsOverTheStore() throws Exception {
        closedFiveMinutesAgo();
        tx.executeWithoutResult(ignored -> {
            // o horario que acabou passa a ser o do profissional; a loja fica 24h
            var store = establishmentRepository.findById(UUID.fromString(storeId)).orElseThrow();
            DayHours ended = store.getBusinessHours().on(BusinessClock.today());
            store.applyBusinessHours(store.getBusinessHours().withOpenDay(BusinessClock.today(),
                    DayHours.open(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT), BusinessClock.today()));
            establishmentRepository.save(store);
            Professional p = professional();
            p.applyWorkingHours(p.getWorkingHours().withOpenDay(BusinessClock.today(), ended, BusinessClock.today()));
            professionalRepository.save(p);
        });
        patchMe("status", "{\"status\":\"WORKING\"}");

        assertClosesByItself();
    }

    @Test
    @DisplayName("o profissional fecha mais tarde que a loja: no fechamento da loja ele ainda nao e avisado")
    void professionalClosesLater_isNotPromptedYet() throws Exception {
        patchMe("status", "{\"status\":\"WORKING\"}");
        closedFiveMinutesAgo();
        tx.executeWithoutResult(ignored -> {
            Professional p = professional();
            p.applyWorkingHours(p.getWorkingHours().withOpenDay(BusinessClock.today(),
                    DayHours.open(LocalTime.MIDNIGHT, LocalTime.of(23, 59)), BusinessClock.today()));
            professionalRepository.save(p);
        });

        assertThat(prompted()).isFalse();
    }

    @Test
    @DisplayName("servidor parado na hora de fechar, ou loja que ja amanheceu aberta: fecha quando ele volta, sem prazo")
    void lateServer_stillCloses() throws Exception {
        patchMe("status", "{\"status\":\"WORKING\"}");
        shiftStartedHoursAgo(48);
        closedFiveMinutesAgo();
        horizonHours(0); // o fechamento ja esta fora da janela "logo apos"

        assertThat(autoCloseService.nextEventAt()).as("o despertador toca ja").isPresent()
                .get().satisfies(at -> assertThat(at).isBeforeOrEqualTo(OffsetDateTime.now()));
        assertClosesByItself();
    }

    @Test
    @DisplayName("quem chegou depois daquele fechamento, fora da janela, chegou cedo para abrir: sem aviso")
    void earlyArrival_isNotPrompted() throws Exception {
        closedFiveMinutesAgo();
        horizonHours(0);
        patchMe("status", "{\"status\":\"WORKING\"}");

        assertThat(prompted()).isFalse();
    }

    @Test
    @DisplayName("com cliente na fila a loja espera; o cliente desiste (sem finalizar) e ela fecha")
    void drainedByLeaving_closes() throws Exception {
        patchMe("status", "{\"status\":\"WORKING\"}");
        patchMe("accepting-new", "{\"value\":true}");
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String created = mvc.perform(post("/attendances").header("Authorization", client.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new AttendanceRequest(professionalId,
                                UUID.fromString(storeId), UUID.fromString(client.id()), List.of(serviceId),
                                AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 30, OffsetDateTime.now(), null))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String attendanceId = new JSONObject(created).getString("id");
        closedFiveMinutesAgo();

        assertThat(prompted()).isTrue();
        graceExpires();
        assertThat(professional().getWorkStatus()).as("com cliente, ninguem sai").isEqualTo(ProfessionalStatus.WORKING);
        assertThat(prompted()).as("sem novo aviso enquanto espera").isFalse();

        mvc.perform(delete("/attendances/" + attendanceId + "/leave-queue").header("Authorization", client.token()))
                .andExpect(status().isOk());
        graceExpires();

        assertThat(professional().getWorkStatus()).isEqualTo(ProfessionalStatus.OFF);
        assertStore("CLOSED");
    }

    @Test
    @DisplayName("mudar a hora de fechar rearma o despertador")
    void changingHours_rearmsTheTimer() throws Exception {
        patchMe("status", "{\"status\":\"WORKING\"}");
        ReflectionTestUtils.setField(scheduler, "autoArm", true);
        try {
            StringBuilder days = new StringBuilder();
            for (java.time.DayOfWeek day : java.time.DayOfWeek.values()) {
                days.append(String.format("{\"day\":\"%s\",\"closed\":false,\"opens\":\"00:00\",\"closes\":\"23:59\"},", day));
            }
            mvc.perform(put("/establishment/{id}/hours/weekly", storeId)
                            .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"days\":[" + days.substring(0, days.length() - 1) + "]}"))
                    .andExpect(status().isOk());
            assertThat(ReflectionTestUtils.getField(scheduler, "pending")).as("timer armado").isNotNull();
        } finally {
            ReflectionTestUtils.setField(scheduler, "autoArm", false);
            ReflectionTestUtils.invokeMethod(scheduler, "cancelPending");
        }
    }
}
