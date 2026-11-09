package com.ospaulos.vupth.integrations.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** historico-relatorios-lento (09/11): o semeador de staging cria cortes finalizados que o historico e o relatorio enxergam. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = "vupth.test-seed.enabled=true")
class SeedFinishedAttendancesIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    private final Faker faker = new Faker();

    @Test
    @DisplayName("POST /test/finished-attendances?count=25: 25 cortes no historico e no relatorio do profissional; cliente leva 404")
    void seeds() throws Exception {
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Profissional");
        assertThat(mvc.perform(post("/establishment/" + establishmentId + "/service-items").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", pro.token())
                .content(mapper.writeValueAsString(new ServiceItemRequest(UUID.fromString(establishmentId), ServiceItemType.CORTE_TESOURA,
                        "Corte", BigDecimal.valueOf(40), 30, null, null)))).andReturn().getResponse().getStatus()).isEqualTo(201);

        var r = mvc.perform(post("/test/finished-attendances").param("count", "25").param("days", "30")
                .header("Authorization", pro.token())).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(new JSONObject(r.getResponse().getContentAsString()).getInt("created")).isEqualTo(25);

        JSONObject page = new JSONObject(mvc.perform(get("/attendances").param("professionalId", pro.id())
                .param("page", "0").param("size", "20").header("Authorization", pro.token())).andReturn().getResponse().getContentAsString());
        assertThat(page.getLong("totalItems")).isEqualTo(25);

        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        assertThat(mvc.perform(post("/test/finished-attendances").header("Authorization", client.token())).andReturn()
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET /test/db-latency: a latencia do SELECT 1 e o plano da fila de espera do profissional logado")
    void dbLatency() throws Exception {
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Profissional");
        JSONObject body = new JSONObject(mvc.perform(get("/test/db-latency").param("n", "3").header("Authorization", pro.token()))
                .andReturn().getResponse().getContentAsString());
        assertThat(body.getInt("runs")).isEqualTo(3);
        assertThat(body.has("select1_avg_ms")).isTrue();
        assertThat(body.getJSONArray("waiting_queue_plan").toString()).contains("Execution Time");
    }
}
