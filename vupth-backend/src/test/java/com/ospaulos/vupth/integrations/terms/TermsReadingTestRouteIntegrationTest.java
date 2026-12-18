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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * rota-de-teste-dos-termos (DEC-350): {@code DELETE /test/terms-reading} apaga a leitura dos termos (a propria ou a de um e-mail), e a
 * conta volta a precisar ler. So existe com {@code vupth.test-seed.enabled=true} (staging e testes; ver TestSeedGuardTest).
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.test-seed.enabled=true",
        "vupth.terms.required-version=2026-12-11", "vupth.terms.baseline-version=2026-11-15"})
class TermsReadingTestRouteIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private final Faker faker = new Faker();

    @Test
    @DisplayName("sem e-mail: apaga a leitura do proprio logado e ele volta a precisar ler")
    void clearsOwnReading() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(get("/profile/me/terms-reading").header("Authorization", client.token()))
                .andExpect(jsonPath("$.required").value(false));

        mvc.perform(delete("/test/terms-reading").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(client.id()))
                .andExpect(jsonPath("$.removed").value(1))
                .andExpect(jsonPath("$.required").value(true));

        mvc.perform(get("/profile/me/terms-reading").header("Authorization", client.token()))
                .andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.read_at").doesNotExist());
    }

    @Test
    @DisplayName("com e-mail: apaga a leitura dessa conta; apagar de novo tira 0 linhas")
    void clearsByEmail() throws Exception {
        var caller = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var target = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String email = target.email();

        mvc.perform(delete("/test/terms-reading").param("email", email).header("Authorization", caller.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(target.id()))
                .andExpect(jsonPath("$.removed").value(1));
        mvc.perform(get("/profile/me/terms-reading").header("Authorization", target.token()))
                .andExpect(jsonPath("$.required").value(true));
        mvc.perform(get("/profile/me/terms-reading").header("Authorization", caller.token()))
                .andExpect(jsonPath("$.required").value(false));

        mvc.perform(delete("/test/terms-reading").param("email", email).header("Authorization", caller.token()))
                .andExpect(jsonPath("$.removed").value(0));
    }

    @Test
    @DisplayName("e-mail que nao existe: 404; sem token: 401")
    void guards() throws Exception {
        var caller = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(delete("/test/terms-reading").param("email", "ninguem-" + System.nanoTime() + "@example.com")
                        .header("Authorization", caller.token()))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/test/terms-reading")).andExpect(status().isUnauthorized());
    }
}
