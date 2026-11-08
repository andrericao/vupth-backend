package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.estimate.AttendanceEstimateRepository;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyNoticeRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
 * Integration tests — guardar-dados-do-painel (Andre, 08/11): a saida da fila (hora, posicao, horario previsto), o historico da
 * previsao e a resposta a queda brusca ficam guardados.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PanelDataIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired AttendanceEstimateRepository estimateRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired VacancyRepository vacancyRepository;
    @Autowired VacancyNoticeRepository noticeRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    @MockBean PushNotificationPublisher pushPublisher;

    private final Faker faker = new Faker();
    String ownerToken, professionalId, establishmentId;
    UUID corte;

    private record Q(String id, String token) {}

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerToken = owner.token();
        this.professionalId = owner.id();
        this.establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerToken, establishmentId, "Owner Professional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON).header("Authorization", ownerToken)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(UUID.fromString(establishmentId),
                                ServiceItemType.CORTE_TESOURA, "Corte", BigDecimal.valueOf(40), 40, null, null))))
                .andReturn();
        this.corte = UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id"));
    }

    @AfterEach
    void clear() {
        noticeRepository.deleteAll();
        vacancyRepository.deleteAll();
        swapOfferRepository.deleteAll();
        estimateRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private Q enqueue() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(corte), AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 40,
                OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token()).content(mapper.writeValueAsString(request))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), client.token());
    }

    @Test
    @DisplayName("sair da fila guarda a hora, a posicao (2a) e o horario previsto naquele momento")
    void exitIsRecorded() throws Exception {
        enqueue();
        Q b = enqueue();
        OffsetDateTime expected = attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow().getScheduledTime();
        mvc.perform(delete("/attendances/{id}/leave-queue", b.id()).header("Authorization", b.token())).andReturn();

        Attendance left = attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow();
        assertThat(left.getStatus()).isEqualTo(AttendanceStatus.CANCELLED);
        assertThat(left.getLeftAt()).isNotNull();
        assertThat(left.getLeftPosition()).isEqualTo(2);
        assertThat(left.getLeftExpectedStart().toInstant()).isEqualTo(expected.toInstant());
    }

    @Test
    @DisplayName("historico da previsao: a da entrada e cada mudanca (o da frente foi para o final: a previsao de B mudou)")
    void estimateHistory() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        assertThat(estimateRepository.findByAttendanceIdOrderByRecordedAtAsc(UUID.fromString(b.id()))).hasSizeGreaterThanOrEqualTo(1);
        mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token())).andReturn();
        var history = estimateRepository.findByAttendanceIdOrderByRecordedAtAsc(UUID.fromString(b.id()));
        assertThat(history).hasSizeGreaterThanOrEqualTo(2);
        assertThat(history.get(history.size() - 1).getEstimatedStart())
                .isBefore(history.get(0).getEstimatedStart());
    }

    @Test
    @DisplayName("resposta a queda brusca: o 'ok' fica guardado (OK) com a hora")
    void dropResponseRecorded() throws Exception {
        Q a = enqueue();
        Q b = enqueue();
        mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token())).andReturn();
        assertThat(attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow().getSuddenDropAt()).isNotNull();
        mvc.perform(post("/attendances/{id}/sudden-drop/ack", b.id()).header("Authorization", b.token())).andReturn();
        Attendance after = attendanceRepository.findById(UUID.fromString(b.id())).orElseThrow();
        assertThat(after.getSuddenDropResponse()).isEqualTo("OK");
        assertThat(after.getSuddenDropResponseAt()).isNotNull();
    }
}
