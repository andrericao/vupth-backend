package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.feature.AppFeature;
import com.ospaulos.vupth.domain.feature.AppFeatureRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * O pedido de encaixe pelas rotas (DEC-136 a 141, DEC-592): negociar, recusar, cancelar, vencer, o sigilo e as recusas do pedido.
 * A chave 'encaixe' nasce desligada; este teste a liga e desliga no fim.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FitInRequestIntegrationTest {

    private static final String BASE = "/attendances/fit-in-requests";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired AppFeatureRepository features;

    private final Faker faker = new Faker();
    private TestUserUtils.UserAuthAndToken pro;
    private TestUserUtils.UserAuthAndToken client;
    private String establishmentId;
    private String itemId;

    @BeforeAll
    void shop() throws Exception {
        pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(professionalIntervalRepository.findByProfessional_Id(UUID.fromString(pro.id())));
        itemId = json(call("POST", "/establishment/" + establishmentId + "/service-items", pro.token(),
                new ServiceItemRequest(UUID.fromString(establishmentId), ServiceItemType.CORTE_TESOURA, "Corte",
                        BigDecimal.valueOf(50), 30, null, null)).andExpect(status().isCreated())).get("id").asText();
        setKey(true);
    }

    @AfterAll
    void keyOff() {
        setKey(false);
    }

    @BeforeEach
    void newClient() throws Exception {
        client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
    }

    private void setKey(boolean on) {
        AppFeature f = features.findById("encaixe").orElseThrow();
        f.apply(on, on ? 100 : 0, List.of(), List.of(), List.of(), null, OffsetDateTime.now());
        features.save(f);
    }

    private ResultActions call(String method, String path, String token, Object body) throws Exception {
        var builder = request(HttpMethod.valueOf(method), path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON);
        return mvc.perform(body == null ? builder : builder.content(mapper.writeValueAsString(body)));
    }

    private JsonNode json(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString());
    }

    /** Hoje, num horario que ainda nao passou (perto da meia-noite, o ultimo minuto do dia). */
    private static OffsetDateTime laterToday() {
        OffsetDateTime now = OffsetDateTime.now(BusinessClock.zone());
        OffsetDateTime lastMinute = now.toLocalDate().atTime(23, 59).atZone(BusinessClock.zone()).toOffsetDateTime();
        OffsetDateTime candidate = now.plusMinutes(30);
        return candidate.isBefore(lastMinute) ? candidate : lastMinute;
    }

    private ResultActions ask(List<String> items, OffsetDateTime at, String extra) throws Exception {
        return call("POST", BASE, client.token(), Map.of("professional_id", pro.id(), "service_item_ids", items,
                "ahead_count", 0, "desired_time", at.toString(), "extra", new BigDecimal(extra)));
    }

    private String open(String extra) throws Exception {
        return json(ask(List.of(itemId), laterToday(), extra).andExpect(status().isCreated())).get("id").asText();
    }

    private ResultActions act(String id, String action, String token) throws Exception {
        return call("PUT", BASE + "/" + id + "/" + action, token, null);
    }

    private ResultActions counter(String id, String token, String extra) throws Exception {
        return call("PUT", BASE + "/" + id + "/counter", token, Map.of("extra", new BigDecimal(extra)));
    }

    private static void refused(ResultActions r, int http, String code) throws Exception {
        r.andExpect(status().is(http)).andExpect(jsonPath("$.code").value(code));
    }

    private int attendancesOfTheClient() {
        return jdbc.queryForObject("SELECT count(*) FROM attendance WHERE client_id = ?", Integer.class, UUID.fromString(client.id()));
    }

    @Test
    @DisplayName("negociar: cada um so na sua vez; o cliente aceita a contraproposta e ela vira o adicional do atendimento")
    void negotiate() throws Exception {
        String id = open("10.00");
        refused(counter(id, client.token(), "12.00"), 409, "FIT_IN_NOT_YOUR_TURN");
        refused(act(id, "accept", client.token()), 409, "FIT_IN_NOT_YOUR_TURN");
        refused(counter(id, pro.token(), "-1.00"), 422, "FIT_IN_INVALID");

        counter(id, pro.token(), "20.00").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COUNTERED"))
                .andExpect(jsonPath("$.last_offer_by").value("PROFESSIONAL")).andExpect(jsonPath("$.current_extra").value(20.00));
        refused(act(id, "accept", pro.token()), 409, "FIT_IN_NOT_YOUR_TURN");

        counter(id, client.token(), "15.00").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.last_offer_by").value("CLIENT"));
        counter(id, pro.token(), "16.00").andExpect(status().isOk());
        assertThat(attendancesOfTheClient()).isZero();

        JsonNode done = json(act(id, "accept", client.token()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED")).andExpect(jsonPath("$.final_extra").value(16.00))
                .andExpect(jsonPath("$.professional_share").value(8.00)).andExpect(jsonPath("$.app_share").value(8.00)));
        assertThat(jdbc.queryForObject("SELECT fit_in_extra FROM attendance WHERE id = ?", BigDecimal.class,
                UUID.fromString(done.get("attendance_id").asText()))).isEqualByComparingTo("16.00");
        refused(act(id, "accept", client.token()), 409, "FIT_IN_CLOSED");
        assertThat(attendancesOfTheClient()).isEqualTo(1);
    }

    @Test
    @DisplayName("recusar e so do profissional, cancelar e so do cliente; fechado, ninguem mais mexe e da para pedir de novo")
    void declineAndCancel() throws Exception {
        String declined = open("10.00");
        refused(act(declined, "decline", client.token()), 409, "FIT_IN_NOT_YOUR_TURN");
        act(declined, "decline", pro.token()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DECLINED"));
        refused(act(declined, "accept", pro.token()), 409, "FIT_IN_CLOSED");

        String cancelled = open("10.00");
        refused(act(cancelled, "cancel", pro.token()), 409, "FIT_IN_NOT_YOUR_TURN");
        act(cancelled, "cancel", client.token()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        refused(counter(cancelled, pro.token(), "12.00"), 409, "FIT_IN_CLOSED");

        call("GET", BASE, client.token(), null).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        assertThat(attendancesOfTheClient()).isZero();
    }

    @Test
    @DisplayName("as recusas do pedido: um aberto por vez, so hoje e no futuro, adicional nao negativo, servico deste profissional")
    void refusals() throws Exception {
        refused(ask(List.of(itemId), OffsetDateTime.now().minusMinutes(5), "10.00"), 409, "FIT_IN_ONLY_TODAY");
        refused(ask(List.of(itemId), OffsetDateTime.now().plusDays(1), "10.00"), 409, "FIT_IN_ONLY_TODAY");
        refused(ask(List.of(itemId), laterToday(), "-0.01"), 422, "FIT_IN_INVALID");
        refused(ask(List.of(UUID.randomUUID().toString()), laterToday(), "10.00"), 422, "FIT_IN_INVALID");
        open("10.00");
        refused(ask(List.of(itemId), laterToday(), "10.00"), 409, "FIT_IN_ALREADY_OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fit_in_request WHERE client_id = ?", Integer.class,
                UUID.fromString(client.id()))).isEqualTo(1);
    }

    @Test
    @DisplayName("o horario pedido passou: o pedido aparece vencido e nao pode mais ser aceito")
    void expires() throws Exception {
        String id = open("10.00");
        jdbc.update("UPDATE fit_in_request SET desired_time = now() - interval '1 minute' WHERE id = ?", UUID.fromString(id));
        call("GET", BASE + "/" + id, client.token(), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        refused(act(id, "accept", pro.token()), 409, "FIT_IN_CLOSED");
        assertThat(attendancesOfTheClient()).isZero();
    }

    @Test
    @DisplayName("sigilo (DEC-141): para outro usuario, o pedido responde como um id que nao existe; o apoio e so do profissional")
    void secrecy() throws Exception {
        String id = open("10.00");
        var stranger = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        for (String target : List.of(id, UUID.randomUUID().toString())) {
            refused(call("GET", BASE + "/" + target, stranger.token(), null), 404, "FIT_IN_NOT_FOUND");
            for (String action : List.of("accept", "decline", "cancel")) {
                refused(act(target, action, stranger.token()), 404, "FIT_IN_NOT_FOUND");
            }
            refused(counter(target, stranger.token(), "1.00"), 404, "FIT_IN_NOT_FOUND");
        }
        call("GET", BASE, stranger.token(), null).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        refused(call("GET", BASE + "/" + id + "/support", client.token(), null), 404, "FIT_IN_NOT_FOUND");
        call("GET", BASE + "/" + id + "/support", pro.token(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.durationMinutes").value(30));
        call("GET", BASE + "/" + id, client.token(), null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
    }
}
