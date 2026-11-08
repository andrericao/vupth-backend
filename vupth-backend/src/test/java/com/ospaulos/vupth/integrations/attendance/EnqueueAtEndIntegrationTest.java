package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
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
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Integration tests — BAK-7 entrada-na-fila-sem-recalculo (08/11). O app manda scheduledTime = agora ao entrar; a fila e
 * ordenada por scheduledTime, entao o novo furava a fila. Agora quem entra vai para o fim, com a previsao certa.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EnqueueAtEndIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    private final Faker faker = new Faker();

    String ownerProfToken, professionalId, establishmentId;
    List<UUID> fortyMinutes;

    @BeforeAll
    void setup() throws Exception {
        var ownerProf = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerProfToken = ownerProf.token();
        this.professionalId = ownerProf.id();
        this.establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerProfToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerProfToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));

        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerProfToken)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(
                                UUID.fromString(establishmentId), ServiceItemType.CORTE_TESOURA, "Corte e barba",
                                BigDecimal.valueOf(50), 40, null, null))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        this.fortyMinutes = List.of(UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id")));
    }

    @AfterEach
    void clearQueue() {
        attendanceRepository.deleteAll();
    }

    /** Entra como o app: scheduledTime = agora. Devolve o corpo da resposta. */
    private JSONObject enqueue() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(
                UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), fortyMinutes, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 40, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token())
                        .content(mapper.writeValueAsString(request)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new JSONObject(r.getResponse().getContentAsString());
    }

    private Attendance load(JSONObject body) throws Exception {
        return attendanceRepository.findById(UUID.fromString(body.getString("id"))).orElseThrow();
    }

    @Test
    @DisplayName("quem entra vai para o fim: cada novo fica 40 min depois do anterior, na ordem de chegada")
    void newcomerGoesToEnd() throws Exception {
        JSONObject a = enqueue();
        JSONObject b = enqueue();
        JSONObject c = enqueue();

        Attendance ta = load(a), tb = load(b), tc = load(c);
        assertThat(Duration.between(ta.getScheduledTime(), tb.getScheduledTime()).toMinutes()).isBetween(39L, 41L);
        assertThat(Duration.between(tb.getScheduledTime(), tc.getScheduledTime()).toMinutes()).isBetween(39L, 41L);

        List<UUID> order = attendanceRepository.findWaitingQueueByProfessionalAndEstablishment(
                        UUID.fromString(professionalId), UUID.fromString(establishmentId))
                .stream().map(Attendance::getId).toList();
        assertThat(order).containsExactly(ta.getId(), tb.getId(), tc.getId());
    }

    @Test
    @DisplayName("a resposta da entrada ja traz a previsao do fim da fila (o app re-ancora por ela)")
    void responseCarriesEndOfQueueEstimate() throws Exception {
        JSONObject a = enqueue();
        JSONObject b = enqueue();
        OffsetDateTime aTime = load(a).getScheduledTime();
        OffsetDateTime bReturned = OffsetDateTime.parse(b.getString("scheduledTime"));
        assertThat(Duration.between(aTime, bReturned).toMinutes()).isBetween(39L, 41L);
    }
}
