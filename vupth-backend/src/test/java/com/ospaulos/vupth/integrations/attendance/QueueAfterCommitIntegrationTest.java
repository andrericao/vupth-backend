package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse;
import com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse;
import com.ospaulos.vupth.api.queue.offer.dto.request.SwapOfferCreateRequest;
import com.ospaulos.vupth.api.queue.swap.dto.request.SwapRequestCreateRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.offer.SwapOfferDirection;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.swap.repository.QueueSwapRequestRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * fila-desatualizada-no-aceite: a fila que sai pelo tempo real ja traz a mudanca que a provocou. Antes, o aceite da
 * solicitacao e as duas trocas avisavam antes de gravar, e a mensagem saia com a fila antiga.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QueueAfterCommitIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired CutRequestRepository cutRequestRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired QueueSwapRequestRepository swapRequestRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired QueueWebSocketPublisher queuePublisher;
    @SpyBean SimpMessagingTemplate messaging;
    @MockBean PushNotificationPublisher push;

    private final Faker faker = new Faker();
    private String proToken, proId, storeId, serviceId;

    private record Queued(String id, String token, String clientId) {}

    @BeforeEach
    void setup() throws Exception {
        Mockito.when(push.notifyUser(any(), anyString(), anyString(), anyMap())).thenReturn(true); // ha aparelho
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        proToken = owner.token();
        proId = owner.id();
        storeId = TestUserUtils.becomeOwner(mvc, mapper, faker, proToken).id(); // nasce fechada: hoje, so por solicitacao
        noonAtTheStore();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, proToken, storeId, "Prof");
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(proId)));
        serviceId = TestUserUtils.createServiceItem(mvc, mapper, storeId, proToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
    }

    @AfterEach
    void clean() {
        cutRequestRepository.deleteAll();
        swapOfferRepository.deleteAll();
        swapRequestRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    /** Agora e meio-dia na loja: a fila cabe no mesmo dia, mesmo com a suite rodando a noite. */
    private void noonAtTheStore() {
        int offset = 12 - OffsetDateTime.now(ZoneOffset.UTC).getHour();
        String zone = "Etc/GMT" + (offset > 0 ? "-" : "+") + Math.abs(offset); // em Etc/GMT o sinal e invertido
        jdbc.update("UPDATE establishment SET time_zone = ? WHERE id = ?", zone, UUID.fromString(storeId));
    }

    private void openStore() {
        TestUserUtils.openEstablishment(establishmentRepository, storeId);
        TestUserUtils.startShift(professionalRepository, storeId);
    }

    private String created(MockHttpServletRequestBuilder request, String token, Object body) throws Exception {
        return new JSONObject(mvc.perform(request.contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private Queued enqueue() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String id = created(post("/attendances"), client.token(), new AttendanceRequest(
                UUID.fromString(proId), UUID.fromString(storeId), UUID.fromString(client.id()),
                List.of(UUID.fromString(serviceId)), AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 30, OffsetDateTime.now(), null));
        return new Queued(id, client.token(), client.id());
    }

    /** A ultima fila enviada pelo canal da loja, na ordem. */
    private List<String> lastQueueSent() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messaging, atLeastOnce()).convertAndSend(eq("/topic/establishment/" + storeId + "/queue"), payload.capture());
        var snapshot = (EstablishmentWithProfessionalsResponse) payload.getValue();
        return snapshot.professionals().get(0).waitingList().stream()
                .map(AttendanceInQueueResponse::id).map(UUID::toString).toList();
    }

    /** O "ja avisado" ficou gravado: outra mudanca na fila nao repete o push. */
    private void assertNextNotifiedOnce(String attendanceId, String clientId) {
        assertThat(attendanceRepository.findById(UUID.fromString(attendanceId)).orElseThrow().isNextNotified()).isTrue();
        Mockito.clearInvocations(push);
        queuePublisher.broadcastQueue(UUID.fromString(storeId));
        verify(push, Mockito.never()).notifyUser(eq(UUID.fromString(clientId)), anyString(), anyString(),
                argThat((Map<String, Object> data) -> "QUEUE_NEXT_IN_LINE".equals(data.get("type"))));
    }

    @Test
    @DisplayName("solicitacao de hoje aceita: a fila enviada ja traz o cliente, que e avisado uma vez")
    void acceptedRequestIsInTheQueueSent() throws Exception {
        var ana = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String request = created(post("/attendances/cut-requests"), ana.token(), Map.of("professionalId", proId,
                "establishmentId", storeId, "serviceItemIds", List.of(serviceId)));

        String attendance = new JSONObject(mvc.perform(patch("/attendances/cut-requests/{id}/accept", request)
                        .header("Authorization", proToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).getString("resulting_attendance_id");

        assertThat(lastQueueSent()).containsExactly(attendance);
        assertNextNotifiedOnce(attendance, ana.id());
    }

    @Test
    @DisplayName("oferta aceita: a fila enviada ja vem trocada")
    void acceptedOfferIsInTheQueueSent() throws Exception {
        openStore();
        Queued first = enqueue();
        Queued second = enqueue();
        String offer = created(post("/swap-offers"), second.token(),
                new SwapOfferCreateRequest(UUID.fromString(second.id()), null, null, SwapOfferDirection.EARLIER));
        Mockito.clearInvocations(messaging);

        mvc.perform(patch("/swap-offers/{id}/accept", offer).header("Authorization", first.token())).andExpect(status().isOk());

        assertThat(lastQueueSent()).containsExactly(second.id(), first.id());
        assertNextNotifiedOnce(second.id(), second.clientId());
    }

    @Test
    @DisplayName("troca aceita: a fila enviada ja vem trocada")
    void acceptedSwapIsInTheQueueSent() throws Exception {
        openStore();
        Queued first = enqueue();
        Queued second = enqueue();
        String swap = created(post("/swap-requests"), second.token(),
                new SwapRequestCreateRequest(UUID.fromString(second.id()), UUID.fromString(first.id())));
        Mockito.clearInvocations(messaging);

        mvc.perform(patch("/swap-requests/{id}", swap).param("accept", "true").header("Authorization", first.token()))
                .andExpect(status().isOk());

        assertThat(lastQueueSent()).containsExactly(second.id(), first.id());
        assertNextNotifiedOnce(second.id(), second.clientId());
    }
}
