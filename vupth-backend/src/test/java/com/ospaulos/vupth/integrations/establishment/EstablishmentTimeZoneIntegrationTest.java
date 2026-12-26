package com.ospaulos.vupth.integrations.establishment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** fuso-da-loja (DEC-519): as respostas que trazem hora da loja dizem o fuso dela, pelo nome. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EstablishmentTimeZoneIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    private String ownerToken, establishmentId;

    @BeforeAll
    void setup() throws Exception {
        Faker faker = new Faker();
        ownerToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
    }

    private void everyResponseSays(String zone) throws Exception {
        String expected = "\"time_zone\":\"" + zone + "\"";
        for (String url : new String[]{
                "/establishment/mine",
                "/establishment/id/" + establishmentId,
                "/establishment/id/" + establishmentId + "/professionals-with-queue",
                "/establishment/" + establishmentId + "/hours"}) {
            String body = mvc.perform(get(url).header("Authorization", ownerToken))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(body).as(url).contains(expected);
        }
    }

    @Test
    @DisplayName("loja sem fuso definido: America/Sao_Paulo; trocado para Manaus: todas as respostas acompanham")
    void timeZoneInResponses() throws Exception {
        everyResponseSays("America/Sao_Paulo");
        jdbc.update("update establishment set time_zone = 'America/Manaus' where id = ?", UUID.fromString(establishmentId));
        everyResponseSays("America/Manaus");
    }
}
