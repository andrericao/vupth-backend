package com.ospaulos.vupth.integrations.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.assertj.core.api.SoftAssertions;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * faltas-de-teste-da-varredura (DEC-488): cada rota do atendimento chamada por quem nao tem nada com ele. A outra pessoa tem todos os
 * papeis (cliente, profissional e dono de outra loja), entao quem recusa e a posse, nao o papel. Rota nova do atendimento entra na lista.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AttendanceOwnershipIntegrationTest {

    private record Route(String method, String path, String body) {
        static Route of(String method, String path) {
            return new Route(method, path, null);
        }
    }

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
    @DisplayName("o atendimento de outra pessoa: as rotas recusam com 403 ou 404 e nada muda nele")
    void strangerIsRefusedEverywhere() throws Exception {
        var stranger = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        shop(stranger);
        String a = "/attendances/" + attendanceId;
        List<Route> routes = List.of(
                Route.of("GET", a + "/payment"), Route.of("GET", a + "/start-code"),
                Route.of("GET", a + "/no-show-status"),
                Route.of("DELETE", a + "/leave-queue?acknowledgedPenalty=5.00"),
                Route.of("PATCH", a + "/move-to-end"), new Route("PATCH", a + "/service-items", "{\"serviceItemIds\":[\"" + item + "\"]}"),
                new Route("POST", a + "/rating", "{\"score\":1}"), Route.of("POST", a + "/payment/claim"),
                new Route("POST", a + "/payment/confirm", "{\"method\":\"PIX\"}"), Route.of("POST", a + "/payment/refuse"),
                Route.of("PATCH", a + "/start"), Route.of("PATCH", a + "/finish"), Route.of("PATCH", a + "/pause"),
                Route.of("PATCH", a + "/resume"), Route.of("PATCH", a + "/late"), Route.of("PATCH", a + "/undo-late"),
                Route.of("PATCH", a + "/no-show"), Route.of("PATCH", a + "/promote"));
        Map<String, Object> before = row();

        SoftAssertions soft = new SoftAssertions();
        for (Route route : routes) {
            int status = call(route.method(), route.path(), stranger.token(), route.body()).andReturn().getResponse().getStatus();
            soft.assertThat(status).as(route.method() + " " + route.path().replace(attendanceId, "{id}")).isIn(403, 404);
        }
        soft.assertAll();
        assertThat(row()).isEqualTo(before);
    }

    @Test
    @DisplayName("com cliente na fila, o profissional nao sai da loja nem o dono o remove: 409; ele segue vinculado")
    void leaveWithActiveClient() throws Exception {
        call("DELETE", "/professional/me/establishment", pro.token(), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFESSIONAL_HAS_ACTIVE_ATTENDANCES"));
        call("DELETE", "/establishment/" + establishmentId + "/professionals/" + pro.id(), pro.token(), null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROFESSIONAL_HAS_ACTIVE_ATTENDANCES"));
        assertThat(jdbc.queryForObject("SELECT establishment_id FROM professional WHERE id = ?", UUID.class, UUID.fromString(pro.id())))
                .isEqualTo(UUID.fromString(establishmentId));
    }

    @Test
    @DisplayName("a segunda nota do mesmo atendimento: 409 ATTENDANCE_ALREADY_RATED, e vale a primeira")
    void rateTwice() throws Exception {
        call("PATCH", "/attendances/" + attendanceId + "/start", pro.token(), null).andExpect(status().isOk());
        call("PATCH", "/attendances/" + attendanceId + "/finish", pro.token(), null).andExpect(status().isOk());
        String rating = "/attendances/" + attendanceId + "/rating";
        call("POST", rating, client.token(), "{\"score\":5}").andExpect(status().isCreated());
        call("POST", rating, client.token(), "{\"score\":1}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTENDANCE_ALREADY_RATED"));
        assertThat(jdbc.queryForObject("SELECT rating_count FROM professional WHERE id = ?", Long.class, UUID.fromString(pro.id()))).isEqualTo(1L);
    }

    @Test
    @DisplayName("Painel: indicadores, inicios sem codigo e pagamentos contestados abrem para o ADMIN e so para ele")
    void adminReads() throws Exception {
        BaseUser base = userRepository.findById(UUID.fromString(client.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        String period = "?from=2026-12-01T00:00:00Z&to=2026-12-02T00:00:00Z";

        call("GET", "/admin/indicators" + period, client.token(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.finished").isNumber()).andExpect(jsonPath("$.client_return").isArray());
        call("GET", "/admin/start-without-code" + period, client.token(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
        call("GET", "/admin/pagamentos-contestados", client.token(), null).andExpect(status().isOk());
        for (String path : List.of("/admin/indicators", "/admin/start-without-code", "/admin/pagamentos-contestados")) {
            call("GET", path, pro.token(), null).andExpect(status().isForbidden());
        }
    }
}
