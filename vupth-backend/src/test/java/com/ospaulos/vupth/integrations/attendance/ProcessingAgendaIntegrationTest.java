package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.CreateIntentionRequest;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.feature.AppFeature;
import com.ospaulos.vupth.domain.feature.AppFeatureRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** deixar-agindo (DEC-540): o horario marcado reserva so a aplicacao; o tempo agindo fica livre para outro cliente. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProcessingAgendaIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AppFeatureRepository features;
    @Autowired AttendanceRepository attendances;
    @Autowired ProfessionalRepository professionals;
    @Autowired EstablishmentRepository establishments;
    @Autowired ProfessionalIntervalRepository intervals;
    @Autowired TransactionTemplate tx;

    private final Faker faker = new Faker();
    /** Meio-dia UTC de daqui a 10 dias: sem borda de meia-noite e dentro dos 30 do cliente. */
    private final OffsetDateTime base = OffsetDateTime.now(ZoneOffset.UTC).plusDays(10)
            .withHour(12).withMinute(0).withSecond(0).withNano(0);
    private String pro;
    private String client;
    private String professionalId;
    private String establishmentId;
    private String painting;
    private String haircut;
    private String threeTimes;

    @BeforeAll
    void setup() throws Exception {
        setKey(true);
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        pro = owner.token();
        professionalId = owner.id();
        client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro, establishmentId, "Owner Professional");
        TestUserUtils.releaseAgenda(tx, professionals, establishmentId);
        intervals.deleteAll(intervals.findByProfessional_Id(UUID.fromString(professionalId)));
        painting = service("Pintura", 60, 15);
        haircut = service("Corte", 30, null);
        threeTimes = service("Luzes", 60, 15, 10);
        hours(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);
    }

    @AfterEach
    void clear() {
        attendances.deleteAll();
        hours(LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);
    }

    @AfterAll
    void keyOff() {
        setKey(false);
    }

    private void hours(LocalTime opens, LocalTime closes) {
        TestUserUtils.setStatusAndHours(tx, establishments, establishmentId, OpenStatus.OPEN, opens, closes);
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

    private ResultActions book(String name, String serviceId, OffsetDateTime when) throws Exception {
        String body = mapper.writeValueAsString(java.util.Map.of("client_name", name,
                "serviceItemIds", List.of(serviceId), "desiredTime", when.toString()));
        return mvc.perform(post("/attendances/intentions/professional/me").header("Authorization", pro)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions clientBooks(String serviceId, OffsetDateTime when) throws Exception {
        return mvc.perform(post("/attendances/intentions").header("Authorization", client)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(new CreateIntentionRequest(
                        UUID.fromString(professionalId), List.of(UUID.fromString(serviceId)), when))));
    }

    @Test
    @DisplayName("pintura de 60 com 15 de aplicacao as 12:00: 12:10 conflita, 12:15 esta livre para o profissional")
    void professionalBooksWhileItActs() throws Exception {
        book("Ana", painting, base).andExpect(status().isCreated());
        book("Bia", haircut, base.plusMinutes(10)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_CONFLICT"));
        book("Bia", haircut, base.plusMinutes(15)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("o cliente tambem marca no tempo agindo, e os horarios livres mostram so a aplicacao ocupada")
    void clientBooksWhileItActs() throws Exception {
        book("Ana", painting, base).andExpect(status().isCreated());
        mvc.perform(get("/attendances/intentions/professional/{id}", professionalId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.blocks[0].durationMinutes").value(15));
        clientBooks(haircut, base.plusMinutes(10)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_SLOT_TAKEN"));
        clientBooks(haircut, base.plusMinutes(15)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("DEC-555: a finalizacao tambem ocupa; o corte cabe entre a aplicacao e ela, e nao em cima dela")
    void finishingIsBookedToo() throws Exception {
        book("Ana", threeTimes, base).andExpect(status().isCreated()); // ocupa 12:00-12:15 e 12:50-13:00
        mvc.perform(get("/attendances/intentions/professional/{id}", professionalId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.blocks[0].durationMinutes").value(15))
                .andExpect(jsonPath("$.blocks[1].durationMinutes").value(10));
        book("Bia", haircut, base.plusMinutes(25)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_CONFLICT"));
        clientBooks(haircut, base.plusMinutes(25)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_SLOT_TAKEN"));
        clientBooks(haircut, base.plusMinutes(20)).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("DEC-555: a finalizacao de quem marca agora nao cai em cima de quem ja tem horario")
    void ownFinishingRespectsOthers() throws Exception {
        book("Ana", haircut, base.plusMinutes(45)).andExpect(status().isCreated()); // 12:45-13:15
        book("Bia", threeTimes, base).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AGENDA_CONFLICT"));
        book("Bia", threeTimes, base.plusMinutes(25)).andExpect(status().isCreated()); // 12:25-12:40 e 13:15-13:25
    }

    @Test
    @DisplayName("o fechamento segue contando o total: a pintura de 60 nao cabe meia hora antes de fechar")
    void closingCountsTheWholeService() throws Exception {
        var zone = tx.execute(s -> establishments.findById(UUID.fromString(establishmentId)).orElseThrow().zone());
        LocalTime start = base.atZoneSameInstant(zone).toLocalTime();
        hours(start.minusHours(2), start.plusMinutes(30));
        clientBooks(painting, base).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFESSIONAL_AGENDA_FULL"));
        clientBooks(haircut, base).andExpect(status().isCreated());
    }
}
