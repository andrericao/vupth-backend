package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** codigo-de-inicio (DEC-303): o cliente informa o codigo; sem ele, so com motivo, e o cliente confirma ou contesta. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "vupth.start-code.required=true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StartCodeIntegrationTest {

    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;

    private final Faker faker = new Faker();
    String profToken, profId, establishmentId, firstToken, firstId, secondToken, secondId, code;
    List<UUID> serviceItemIds;

    @BeforeAll
    void setup() throws Exception {
        var prof = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        profId = prof.id();
        profToken = prof.token();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, profToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, profToken, establishmentId, "Beto");
        TestUserUtils.releaseAgenda(tx, professionalRepository, establishmentId);
        TestUserUtils.startShift(professionalRepository, establishmentId);
        serviceItemIds = List.of(UUID.fromString(TestUserUtils.createServiceItem(mvc, mapper, establishmentId, profToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id()));
        var first = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        firstToken = first.token();
        firstId = enter(first.id(), first.token(), 5);
        var second = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        secondToken = second.token();
        secondId = enter(second.id(), second.token(), 40);
    }

    private String enter(String clientId, String token, int minutes) throws Exception {
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(profId), UUID.fromString(establishmentId),
                UUID.fromString(clientId), serviceItemIds, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now().plusMinutes(minutes), 30, OffsetDateTime.now());
        return new JSONObject(mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", token).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private org.springframework.test.web.servlet.ResultActions start(String id, String body) throws Exception {
        var req = patch("/attendances/{id}/start", id).header("Authorization", profToken);
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(req);
    }

    @Test
    @Order(10)
    @DisplayName("o cliente pega o codigo de 3 digitos (sempre o mesmo); o profissional nao ve")
    void clientGetsTheCode() throws Exception {
        code = new JSONObject(mvc.perform(get("/attendances/{id}/start-code", firstId).header("Authorization", firstToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).getString("code");
        assertThat(code).matches("\\d{3}");
        mvc.perform(get("/attendances/{id}/start-code", firstId).header("Authorization", firstToken))
                .andExpect(jsonPath("$.code").value(code));
        mvc.perform(get("/attendances/{id}/start-code", firstId).header("Authorization", profToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/attendances/{id}/start-code", firstId).header("Authorization", secondToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @Order(15)
    @DisplayName("estado-do-codigo-de-inicio (DEC-375): ligada, GET /features/me traz codigo_de_inicio ao cliente e ao profissional")
    void appsKnowTheCodeIsOn() throws Exception {
        for (String token : List.of(firstToken, profToken)) {
            mvc.perform(get("/features/me").header("Authorization", token)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled", org.hamcrest.Matchers.hasItem("codigo_de_inicio")));
        }
    }

    @Test
    @Order(20)
    @DisplayName("sem codigo nem motivo: 422 START_CODE_REQUIRED; codigo errado: 422 START_CODE_INVALID; o certo inicia")
    void startWithCode() throws Exception {
        start(firstId, null).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("START_CODE_REQUIRED"));
        String wrong = String.format("%03d", (Integer.parseInt(code) + 1) % 1000);
        start(firstId, "{\"code\":\"" + wrong + "\"}").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("START_CODE_INVALID"));
        assertThat(attendanceRepository.findById(UUID.fromString(firstId)).orElseThrow().getStartCodeAttempts()).isEqualTo(1);
        start(firstId, "{\"code\":\"" + code + "\"}").andExpect(status().isOk());
        assertThat(attendanceRepository.findById(UUID.fromString(firstId)).orElseThrow().getStatus())
                .isEqualTo(AttendanceStatus.IN_PROGRESS);
        mvc.perform(patch("/attendances/{id}/finish", firstId).header("Authorization", profToken)).andExpect(status().isOk());
    }

    @Test
    @Order(30)
    @DisplayName("iniciar sem codigo com motivo: o cliente confirma uma vez so; o profissional nao responde por ele")
    void startWithoutCode() throws Exception {
        mvc.perform(get("/attendances/{id}/start-code", secondId).header("Authorization", secondToken)).andExpect(status().isOk());
        start(secondId, "{\"without_code_reason\":\"Cliente sem bateria\"}").andExpect(status().isOk());
        var a = attendanceRepository.findById(UUID.fromString(secondId)).orElseThrow();
        assertThat(a.isStartedWithoutCode()).isTrue();
        assertThat(a.getStartWithoutCodeReason()).isEqualTo("Cliente sem bateria");
        assertThat(a.benefitsOnHold()).isTrue();

        mvc.perform(post("/attendances/{id}/start-confirmation", secondId).header("Authorization", profToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/attendances/{id}/start-confirmation", secondId).header("Authorization", secondToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
                .andExpect(status().isNoContent());
        assertThat(attendanceRepository.findById(UUID.fromString(secondId)).orElseThrow().benefitsOnHold()).isFalse();
        mvc.perform(post("/attendances/{id}/start-confirmation", secondId).header("Authorization", secondToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":false}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("START_CONFIRMATION_NOT_PENDING"));
    }
}
