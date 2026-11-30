package com.ospaulos.vupth.integrations.security;

import com.ospaulos.vupth.VupthApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * cabecalhos-da-api (29/11, SecurityHeaders C): CSP, Referrer-Policy e Permissions-Policy em toda resposta da
 * API, com os mesmos valores no 200 e no 401. O Swagger UI (HTML com script) fica sem a CSP estrita.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityHeadersIntegrationTest {

    @Autowired MockMvc mvc;

    private static void apiHeaders(ResultActions r) throws Exception {
        r.andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Permissions-Policy", "geolocation=(), camera=(), microphone=()"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }

    @Test
    @DisplayName("200 publico (readiness): os tres cabecalhos novos")
    void ok() throws Exception {
        apiHeaders(mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk()));
    }

    @Test
    @DisplayName("401 sem token: os mesmos cabecalhos")
    void unauthorized() throws Exception {
        apiHeaders(mvc.perform(get("/admin/establishments")).andExpect(status().isUnauthorized()));
    }

    @Test
    @DisplayName("Swagger UI: sem a CSP estrita (senao o HTML nao carrega), com os outros dois")
    void swaggerUiWithoutStrictCsp() throws Exception {
        mvc.perform(get("/swagger-ui/index.html"))
                .andExpect(header().doesNotExist("Content-Security-Policy"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Permissions-Policy", "geolocation=(), camera=(), microphone=()"));
    }
}
