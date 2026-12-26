package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.domain.queue.service.HandsOn;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.cut.service.CutRequestService;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * horario-ocupado-avisa-o-cliente (DEC-515): quando outra pessoa fica com o horario, o pedido pendente se encerra sozinho, o cliente
 * e avisado na hora e o profissional nao toca em nada. Pedir um horario que ja tem dono e recusado (409 AGENDA_SLOT_TAKEN).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestSlotTakenIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TransactionTemplate tx;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired CutRequestService cutRequestService;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @MockBean PushNotificationPublisher push;
    @MockBean QueueWebSocketPublisher ws;

    private final Faker faker = new Faker();
    private String proToken, proId, storeId, serviceId; // sem semana montada: o cliente solicita; o servico dura 30 min
    private TestUserUtils.UserAuthAndToken ana, bia;

    @BeforeEach
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        proToken = owner.token();
        proId = owner.id();
        storeId = TestUserUtils.becomeOwner(mvc, mapper, faker, proToken).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, proToken, storeId, "Prof");
        professionalIntervalRepository.deleteAll( // sem o almoco padrao, que daria 409 as 12:00
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(proId)));
        serviceId = TestUserUtils.createServiceItem(mvc, mapper, storeId, proToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        ana = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        bia = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
    }

    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private static OffsetDateTime at(int hour, int minute) {
        return BusinessClock.at(BusinessClock.today().plusDays(3), LocalTime.of(hour, minute));
    }

    private ResultActions ask(TestUserUtils.UserAuthAndToken client, OffsetDateTime when) throws Exception {
        return mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token())
                .content(mapper.writeValueAsString(Map.of("professionalId", proId, "establishmentId", storeId,
                        "serviceItemIds", List.of(serviceId), "desiredTime", when.toString()))));
    }

    private UUID request(TestUserUtils.UserAuthAndToken client, OffsetDateTime when) throws Exception {
        return UUID.fromString(new JSONObject(ask(client, when).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).getString("id"));
    }

    private ResultActions professionalBooks(OffsetDateTime when) throws Exception {
        return mvc.perform(post("/attendances/intentions/professional/me").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", proToken)
                .content(mapper.writeValueAsString(Map.of("client_name", "Seu Zé",
                        "serviceItemIds", List.of(serviceId), "desiredTime", when.toString()))));
    }

    private CutRequestStatus statusOf(UUID id) {
        return cutRequestRepository.findById(id).orElseThrow().getStatus();
    }

    @Test
    @DisplayName("o profissional marca outra pessoa no horario: o pedido se encerra, a cliente e avisada e ele nao recebe push")
    void professionalBookingClosesTheRequest() throws Exception {
        UUID crossed = request(ana, at(10, 0));
        UUID touching = request(bia, at(10, 45)); // comeca quando o marcado termina

        professionalBooks(at(10, 15)).andExpect(status().isCreated());

        assertThat(statusOf(crossed)).isEqualTo(CutRequestStatus.EXPIRED);
        assertThat(statusOf(touching)).isEqualTo(CutRequestStatus.PENDING);
        mvc.perform(get("/attendances/cut-requests/mine").header("Authorization", ana.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        ArgumentCaptor<QueueNotification> notice = ArgumentCaptor.forClass(QueueNotification.class);
        verify(ws).notifyClient(eq(UUID.fromString(ana.id())), notice.capture());
        assertThat(notice.getValue().type()).isEqualTo("CUT_EXPIRED");
        assertThat(notice.getValue().reason()).isEqualTo("SLOT_TAKEN");
        assertThat(notice.getValue().cutRequestId()).isEqualTo(crossed);
        assertThat(notice.getValue().message()).contains("às 10:00 acabou de ser ocupado. Escolha outro.");
        verify(push).notifyUser(eq(UUID.fromString(ana.id())), eq("Horário ocupado"), contains("Escolha outro"),
                argThat((Map<String, Object> data) -> "SLOT_TAKEN".equals(data.get("reason"))
                        && proId.equals(data.get("professionalId")) && storeId.equals(data.get("establishmentId"))));
        verify(push, never()).notifyUser(eq(UUID.fromString(proId)), anyString(), anyString(),
                argThat((Map<String, Object> data) -> "CUT_EXPIRED".equals(data.get("type"))));
        verify(push, never()).notifyUser(eq(UUID.fromString(bia.id())), anyString(), anyString(), anyMap());
    }

    @Test
    @DisplayName("outra cliente agenda direto, ou muda para o horario: o pedido pendente se encerra")
    void directBookingAndRescheduleCloseTheRequest() throws Exception {
        UUID first = request(ana, at(10, 0));
        UUID second = request(ana, at(15, 0));
        TestUserUtils.releaseAgenda(tx, professionalRepository, storeId); // direto no banco: os pedidos continuam pendentes

        String intention = new JSONObject(mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bia.token())
                        .content(mapper.writeValueAsString(Map.of("professionalId", proId,
                                "serviceItemIds", List.of(serviceId), "desiredTime", at(10, 0).toString()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        assertThat(statusOf(first)).isEqualTo(CutRequestStatus.EXPIRED);
        assertThat(statusOf(second)).isEqualTo(CutRequestStatus.PENDING);

        mvc.perform(patch("/attendances/intentions/{id}", intention).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bia.token())
                        .content(mapper.writeValueAsString(Map.of("desiredTime", at(15, 0).toString()))))
                .andExpect(status().isOk());
        assertThat(statusOf(second)).isEqualTo(CutRequestStatus.EXPIRED);
    }

    @Test
    @DisplayName("pedir um horario que ja tem dono: 409 AGENDA_SLOT_TAKEN, sem gravar nem avisar o profissional; o seguinte vale")
    void requestForATakenSlotIsRefused() throws Exception {
        professionalBooks(at(10, 0)).andExpect(status().isCreated());

        ask(ana, at(10, 15)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AGENDA_SLOT_TAKEN"));
        assertThat(cutRequestRepository.count()).isZero();
        verify(push, never()).notifyUser(eq(UUID.fromString(proId)), anyString(), anyString(), anyMap());

        ask(ana, at(10, 20)).andExpect(status().isCreated()) // cruza 10 min: anda para o fim do marcado (DEC-302)
                .andExpect(jsonPath("$.status").value("PENDING"));
        assertThat(cutRequestRepository.findAll().get(0).getDesiredTime().toInstant()).isEqualTo(at(10, 30).toInstant());
    }

    @Test
    @DisplayName("cruzou ate 10 min: o pedido anda para depois, vence no horario novo, sem encerrar nem avisar, e e aceito nele")
    void smallCrossingMovesTheRequest() throws Exception {
        UUID id = request(ana, at(14, 0));
        professionalBooks(at(13, 40)).andExpect(status().isCreated()); // termina 14:10
        assertMoved(id, at(14, 10));
        verify(push, never()).notifyUser(eq(UUID.fromString(ana.id())), anyString(), anyString(), anyMap());

        mvc.perform(patch("/attendances/cut-requests/{id}/accept", id).header("Authorization", proToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        assertThat(attendanceRepository.findAll()).anyMatch(a -> a.getScheduledTime().isEqual(at(14, 10)));
    }

    @Test
    @DisplayName("nunca adianta: so caberia antes, o pedido se encerra com aviso; cruzou 11 min, tambem")
    void neverMovesEarlier() throws Exception {
        UUID onlyBefore = request(ana, at(10, 0));
        professionalBooks(at(10, 25)).andExpect(status().isCreated());
        assertThat(statusOf(onlyBefore)).isEqualTo(CutRequestStatus.EXPIRED);
        verify(push).notifyUser(eq(UUID.fromString(ana.id())), eq("Horário ocupado"), anyString(), anyMap());

        UUID eleven = request(bia, at(14, 0));
        professionalBooks(at(13, 41)).andExpect(status().isCreated());
        assertThat(statusOf(eleven)).isEqualTo(CutRequestStatus.EXPIRED);
    }

    @Test
    @DisplayName("os 10 min valem no total: o segundo ajuste que passa deles encerra, contando o que o pedido ja andou ao nascer")
    void toleranceIsTheTotal() throws Exception {
        professionalBooks(at(13, 36)).andExpect(status().isCreated()); // termina 14:06
        UUID id = request(ana, at(14, 0)); // nasce 14:06
        assertMoved(id, at(14, 6));

        // o servico do novo marcado termina 14:11: mais 5 min, 11 no total
        assertThat(cutRequestService.closeForTakenSlot(UUID.fromString(proId), null, at(14, 6), HandsOn.common(5))).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo(CutRequestStatus.EXPIRED);
    }

    @Test
    @DisplayName("dentro dos 10 min somados, dois ajustes seguidos valem")
    void twoMovesWithinTheTotal() throws Exception {
        professionalBooks(at(13, 36)).andExpect(status().isCreated());
        UUID id = request(ana, at(14, 0));
        assertThat(cutRequestService.closeForTakenSlot(UUID.fromString(proId), null, at(14, 6), HandsOn.common(4))).isZero();
        assertMoved(id, at(14, 10));
    }

    private void assertMoved(UUID id, OffsetDateTime to) {
        var cut = cutRequestRepository.findById(id).orElseThrow();
        assertThat(cut.getStatus()).isEqualTo(CutRequestStatus.PENDING);
        assertThat(cut.getDesiredTime().toInstant()).isEqualTo(to.toInstant());
        assertThat(cut.getExpiresAt().toInstant()).isEqualTo(to.toInstant());
    }

    @Test
    @DisplayName("o pedido da propria pessoa que ficou com o horario nao se encerra")
    void ownRequestStays() throws Exception {
        UUID own = request(ana, at(10, 0));
        assertThat(cutRequestService.closeForTakenSlot(UUID.fromString(proId), UUID.fromString(ana.id()), at(10, 0), HandsOn.common(30))).isZero();
        assertThat(statusOf(own)).isEqualTo(CutRequestStatus.PENDING);
        assertThat(cutRequestService.closeForTakenSlot(UUID.fromString(proId), null, at(10, 0), HandsOn.common(30))).isEqualTo(1);
        assertThat(cutRequestService.closeForTakenSlot(UUID.fromString(proId), null, at(10, 0), HandsOn.common(30))).isZero(); // um aviso so
    }

    @Test
    @DisplayName("pedir e marcar o mesmo horario no mesmo instante: nunca sobra pedido pendente em horario ocupado")
    void requestAndBookingAtTheSameTime() throws Exception {
        for (int hour = 9; hour < 15; hour++) {
            OffsetDateTime when = at(hour, 0);
            CountDownLatch start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var asked = pool.submit(() -> {
                    start.await();
                    return ask(ana, when).andReturn().getResponse().getStatus();
                });
                var booked = pool.submit(() -> {
                    start.await();
                    return professionalBooks(when).andReturn().getResponse().getStatus();
                });
                start.countDown();
                assertThat(booked.get()).isEqualTo(201);
                assertThat(asked.get()).isIn(201, 409);
            }
            assertThat(cutRequestRepository.findAll()).noneMatch(c -> c.getStatus() == CutRequestStatus.PENDING);
        }
    }
}
