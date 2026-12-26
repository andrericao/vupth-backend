package com.ospaulos.vupth.integrations.user;

import com.ospaulos.vupth.VupthApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** O limite por IP ligado na rota de verdade: o teste de unidade prova a conta, este prova que o filtro esta na frente do login. */
@SpringBootTest(classes = VupthApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.auth.rate-limit.enabled=true", "vupth.auth.rate-limit.max-requests=3"})
class AuthRateLimitIntegrationTest {

    @Autowired MockMvc mvc;

    private ResultActions login() throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"ninguem@vupth.test\",\"password\":\"Senha@123\"}"));
    }

    @Test
    @DisplayName("passou do teto no login: 429 TOO_MANY_REQUESTS com Retry-After; as outras rotas seguem")
    void loginIsLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            login().andExpect(status().isUnauthorized());
        }
        login().andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
        mvc.perform(get("/payment-gateway")).andExpect(status().isOk());
    }
}
