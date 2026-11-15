package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.feature.AppFeature;
import com.ospaulos.vupth.domain.feature.AppFeatureRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Integration tests — encaixe-diluido (DEC-136/190): a chave 'encaixe' do Recursos nasce desligada e, desligada, nenhum endpoint do
 * encaixe funciona (404 FIT_IN_DISABLED). Ligada, o aceite poe o adicional no atendimento, na mesma cobranca do corte.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FitInFeatureKeyIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired AppFeatureRepository features;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    String proToken, professionalId, establishmentId, itemId, clientToken, requestId;

    @BeforeAll
    void setup() throws Exception {
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.proToken = pro.token();
        this.professionalId = pro.id();
        this.establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, proToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, proToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", proToken)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(
                                UUID.fromString(establishmentId), ServiceItemType.CORTE_TESOURA, "Corte",
                                BigDecimal.valueOf(50), 30, null, null))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        this.itemId = new JSONObject(r.getResponse().getContentAsString()).getString("id");
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.clientToken = client.token();
        // o cadastro de teste nao manda nome; o card do encaixe mostra o primeiro nome (BAK-14)
        jdbc.update("UPDATE base_user SET first_name = 'Rafa' WHERE id = ?", UUID.fromString(client.id()));
    }

    @AfterAll
    void keyOff() {
        setKey(false);
    }

    private void setKey(boolean on) {
        AppFeature f = features.findById("encaixe").orElseThrow();
        f.apply(on, on ? 100 : 0, List.of(), List.of(), List.of(), null, OffsetDateTime.now());
        features.save(f);
    }

    /** Hoje, num horario que ainda nao passou (perto da meia-noite, o ultimo minuto do dia). */
    private static OffsetDateTime laterToday() {
        OffsetDateTime now = OffsetDateTime.now(BusinessClock.zone());
        OffsetDateTime lastMinute = now.toLocalDate().atTime(23, 59).atZone(BusinessClock.zone()).toOffsetDateTime();
        OffsetDateTime candidate = now.plusMinutes(30);
        return candidate.isBefore(lastMinute) ? candidate : lastMinute;
    }

    private String body(String extra) throws Exception {
        return new JSONObject()
                .put("professional_id", professionalId)
                .put("service_item_ids", new org.json.JSONArray(List.of(itemId)))
                .put("ahead_count", 0)
                .put("desired_time", laterToday().toString())
                .put("extra", new BigDecimal(extra))
                .toString();
    }

    @Test
    @Order(1)
    @DisplayName("a chave nasce desligada: pedir, listar e aceitar respondem 404 FIT_IN_DISABLED")
    void keyOffByDefault() throws Exception {
        assertThat(features.findById("encaixe").orElseThrow().isEnabled()).isFalse();
        MvcResult create = mvc.perform(post("/attendances/fit-in-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", clientToken).content(body("12.00"))).andReturn();
        assertThat(create.getResponse().getStatus()).isEqualTo(404);
        assertThat(new JSONObject(create.getResponse().getContentAsString()).getString("code")).isEqualTo("FIT_IN_DISABLED");
        assertThat(mvc.perform(get("/attendances/fit-in-requests").header("Authorization", proToken)).andReturn()
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(put("/attendances/fit-in-requests/{id}/accept", UUID.randomUUID()).header("Authorization", proToken))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @Order(2)
    @DisplayName("ligada: o cliente pede com R$ 15,01, o profissional aceita e o atendimento leva o adicional (7,50 e 7,51)")
    void keyOnAcceptPutsTheExtraOnTheCharge() throws Exception {
        setKey(true);
        MvcResult create = mvc.perform(post("/attendances/fit-in-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", clientToken).content(body("15.01"))).andReturn();
        assertThat(create.getResponse().getStatus()).isBetween(200, 201);
        JSONObject created = new JSONObject(create.getResponse().getContentAsString());
        this.requestId = created.getString("id");
        assertThat(created.getString("establishment_name")).isNotBlank();
        assertThat(created.has("professional_name") || created.has("establishment_name")).isTrue();
        // BAK-14 (encaixe-campos-do-mockup): o card do Partner, "Rafa · Corte (30 min)"
        assertThat(created.getString("client_name")).isEqualTo("Rafa");
        assertThat(created.getString("service_name")).isEqualTo("Corte");
        assertThat(created.getInt("duration_minutes")).isEqualTo(30);
        MvcResult support = mvc.perform(get("/attendances/fit-in-requests/{id}/support", requestId).header("Authorization", proToken))
                .andReturn();
        assertThat(support.getResponse().getStatus()).isEqualTo(200);
        JSONObject sup = new JSONObject(support.getResponse().getContentAsString());
        assertThat(sup.has("finishBefore")).as("o fim sem o encaixe").isTrue();
        assertThat(sup.has("mostAffected")).as("fila vazia: ninguem atras, mas a chave vem (nula)").isTrue();

        MvcResult accepted = mvc.perform(put("/attendances/fit-in-requests/{id}/accept", requestId).header("Authorization", proToken))
                .andReturn();
        assertThat(accepted.getResponse().getStatus()).isEqualTo(200);
        JSONObject view = new JSONObject(accepted.getResponse().getContentAsString());
        assertThat(view.getString("status")).isEqualTo("ACCEPTED");

        Attendance a = attendanceRepository.findById(UUID.fromString(view.getString("attendance_id"))).orElseThrow();
        assertThat(a.getFitInExtra()).isEqualByComparingTo("15.01");
        assertThat(a.getFitInProfessionalShare()).isEqualByComparingTo("7.50");
        assertThat(a.getFitInAppShare()).isEqualByComparingTo("7.51");
        assertThat(a.getAmountDue()).as("o cliente paga o corte mais o adicional").isEqualByComparingTo(
                a.getTotalValue().subtract(a.getDiscount()).add(new BigDecimal("15.01")));
    }
}
