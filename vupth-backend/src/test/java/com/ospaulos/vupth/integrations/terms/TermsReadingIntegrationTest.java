package com.ospaulos.vupth.integrations.terms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * leitura-dos-termos (DEC-323 a 325): com uma versao exigida nova, toda conta antiga (dono que nao atende, profissional, cliente)
 * precisa ler; quem se cadastra nasce lido. Versao velha: 409 TERMS_VERSION_OUTDATED. Ler de novo nao muda a data.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.terms.required-version=2026-12-11", "vupth.terms.baseline-version=2026-11-15"})
class TermsReadingIntegrationTest {

    private static final String VERSION = "2026-12-11";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    @Test
    @DisplayName("gateway desligado: ninguem precisa ler; a versao exigida vem na resposta")
    void gatewayOffNothingRequired() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());

        mvc.perform(get("/profile/me/terms-reading").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(VERSION))
                .andExpect(jsonPath("$.required").value(false));
    }

    @Test
    @DisplayName("virada: o dono antigo (sem leitura) precisa ler; o Li grava a data uma vez e o required cai")
    void ownerReadsAfterTurn() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", java.util.UUID.fromString(owner.id()));

        mvc.perform(get("/profile/me/terms-reading").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(true));

        mvc.perform(post("/profile/me/terms-reading").header("Authorization", owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"" + VERSION + "\"}"))
                .andExpect(status().isNoContent());

        String first = mvc.perform(get("/profile/me/terms-reading").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(false))
                .andExpect(jsonPath("$.read_at").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        mvc.perform(post("/profile/me/terms-reading").header("Authorization", owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"" + VERSION + "\"}"))
                .andExpect(status().isNoContent());
        String again = mvc.perform(get("/profile/me/terms-reading").header("Authorization", owner.token()))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(again).get("read_at")).isEqualTo(mapper.readTree(first).get("read_at"));
    }

    @Test
    @DisplayName("cadastro (DEC-324): a conta nasce com a versao atual lida; na virada, quem se cadastrou nao precisa ler")
    void signupBornRead() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);

        mvc.perform(get("/profile/me/terms-reading").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(false))
                .andExpect(jsonPath("$.read_at").isNotEmpty());
    }

    @Test
    @DisplayName("virada (DEC-324): o cliente antigo, sem leitura, tambem precisa ler")
    void oldClientMustRead() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", java.util.UUID.fromString(client.id()));

        mvc.perform(get("/profile/me/terms-reading").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(true));
    }

    @Test
    @DisplayName("versao velha: 409 TERMS_VERSION_OUTDATED; sem versao: 422; sem token: 401")
    void outdatedAndGuards() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);

        mvc.perform(post("/profile/me/terms-reading").header("Authorization", owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"2026-01-01\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TERMS_VERSION_OUTDATED"));

        mvc.perform(post("/profile/me/terms-reading").header("Authorization", owner.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());

        mvc.perform(get("/profile/me/terms-reading")).andExpect(status().isUnauthorized());
    }
}
