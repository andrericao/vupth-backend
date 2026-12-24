package com.ospaulos.vupth.integrations.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Ver e cancelar o atendimento: as partes dele. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OwnAttendanceIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    private final Faker faker = new Faker();
    private TestUserUtils.UserAuthAndToken pro;
    private TestUserUtils.UserAuthAndToken client;
    private String establishmentId;
    private String item;
    private String attendanceId;

    @BeforeEach
    void setup() throws Exception {
        pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        establishmentId = shop(pro);
        item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String body = call("POST", "/attendances", client.token(), "{\"professionalId\":\"" + pro.id() + "\",\"establishmentId\":\""
                + establishmentId + "\",\"serviceItemIds\":[\"" + item + "\"],\"scheduledTime\":\"" + OffsetDateTime.now() + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        attendanceId = mapper.readTree(body).get("id").asText();
    }

    private String shop(TestUserUtils.UserAuthAndToken who) throws Exception {
        String id = TestUserUtils.becomeOwner(mvc, mapper, faker, who.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, id);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, who.token(), id, "Beto");
        TestUserUtils.startShift(professionalRepository, id);
        professionalIntervalRepository.deleteAll(professionalIntervalRepository.findByProfessional_Id(UUID.fromString(who.id())));
        return id;
    }

    private ResultActions call(String method, String path, String token, String body) throws Exception {
        var builder = request(HttpMethod.valueOf(method), path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON);
        return mvc.perform(body == null ? builder : builder.content(body));
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM attendance WHERE id = ?", UUID.fromString(attendanceId));
    }

    @Test
    @DisplayName("ver: o cliente, o profissional e o dono, sim; cancelar: o proprio cliente; os demais, 403 e nada muda")
    void onlyTheParties() throws Exception {
        String path = "/attendances/" + attendanceId;
        String cancel = path + "/cancel?acknowledgedPenalty=5.00";
        var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        shop(other);
        Map<String, Object> before = row();

        call("GET", path, other.token(), null).andExpect(status().isForbidden());
        call("PUT", cancel, other.token(), null).andExpect(status().isForbidden());
        assertThat(row()).isEqualTo(before);

        call("GET", path, client.token(), null).andExpect(status().isOk());
        call("GET", path, pro.token(), null).andExpect(status().isOk());
        call("PUT", cancel, client.token(), null).andExpect(status().isOk());
    }
}
