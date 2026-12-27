package com.ospaulos.vupth.integrations.establishment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.service.StoreTimeZoneCorrector;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
    @Autowired StoreTimeZoneCorrector corrector;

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

    private String place(String state, String city, String zip) {
        return "{\"street\":\"Rua A\",\"number\":\"1\",\"neighborhood\":\"Centro\",\"city\":\"" + city + "\",\"state\":\"" + state
                + "\",\"zipCode\":\"" + zip + "\"}";
    }

    @Test
    @DisplayName("DEC-575: o fuso vem do endereco, muda junto com ele, e a loja antiga se corrige na subida do servico")
    void zoneFollowsTheAddress() throws Exception {
        Faker faker = new Faker();
        ownerToken = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
        UUID store = UUID.fromString(establishmentId);

        String created = mvc.perform(post("/establishments/{id}/addresses", establishmentId).contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerToken).content(place("AM", "Manaus", "69005010")))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        assertThat(created).contains("\"time_zone\":\"America/Manaus\"");
        everyResponseSays("America/Manaus");

        UUID address = jdbc.queryForObject("select address_id from establishment_addresses where establishment_id = ?", UUID.class, store);
        for (String[] move : new String[][]{
                {"AM", "Tabatinga", "69640000", "America/Eirunepe"},
                {"PE", "Fernando de Noronha", "53990000", "America/Noronha"},
                {"SP", "Campinas", "13010000", "America/Sao_Paulo"},
                {"AM", "Eirunep\u00e9", "69880000", "America/Eirunepe"}}) {
            String moved = mvc.perform(patch("/establishments/{id}/addresses/{address}", establishmentId, address)
                            .contentType(MediaType.APPLICATION_JSON).header("Authorization", ownerToken).content(place(move[0], move[1], move[2])))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(moved).as(move[1]).contains("\"time_zone\":\"" + move[3] + "\"");
            everyResponseSays(move[3]);
        }

        // so o numero mudou: o fuso fica
        mvc.perform(patch("/establishments/{id}/addresses/{address}", establishmentId, address).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", ownerToken).content("{\"number\":\"2\"}")).andExpect(status().isOk());
        everyResponseSays("America/Eirunepe");

        // loja de antes, gravada em Sao Paulo com o endereco do Amazonas
        jdbc.update("update establishment set time_zone = 'America/Sao_Paulo' where id = ?", store);
        assertThat(corrector.correct()).isGreaterThanOrEqualTo(1);
        everyResponseSays("America/Eirunepe");
        assertThat(corrector.correct()).as("a segunda vez nao acha nada").isZero();
    }
}
