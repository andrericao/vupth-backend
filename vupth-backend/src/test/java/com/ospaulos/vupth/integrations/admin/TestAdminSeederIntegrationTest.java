package com.ospaulos.vupth.integrations.admin;

import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.admin.model.AdminPermission;
import com.ospaulos.vupth.domain.admin.repository.AdminPermissionRepository;
import com.ospaulos.vupth.domain.admin.repository.AdminTotpRepository;
import com.ospaulos.vupth.domain.admin.service.AdminTotpService;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.admin.TestAdminSeeder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** conta-de-teste-so-na-dev (DEC-340): o admin de teste nasce na partida, so com a trava do staging, convidado e com 2o fator. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "vupth.test-admin.allowed=true",
        "vupth.test-admin.email=painel-teste-it@example.com",
        "TEST_ADMIN_PASSWORD=Senha-de-teste-1",
        "TEST_ADMIN_TOTP_SECRET=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"
})
class TestAdminSeederIntegrationTest {

    private static final String EMAIL = "painel-teste-it@example.com";
    private static final String PASSWORD = "Senha-de-teste-1";
    private static final String SECRET = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TestAdminSeeder seeder;
    @Autowired UserRepository users;
    @Autowired AdminTotpRepository totps;
    @Autowired AdminPermissionRepository permissions;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("na partida: admin convidado (so FINANCE), com 2o fator ativo; entra com senha + codigo, abre Saldo e Dividas e nao abre o resto")
    void bootCreatesGuestAdmin() throws Exception {
        var user = users.findByEmail(EMAIL).orElseThrow();
        assertThat(user.hasRole(RoleType.ADMIN)).isTrue();
        assertThat(totps.findById(user.getId()).orElseThrow().isEnabled()).isTrue();
        assertThat(permissions.permissionsOf(user.getId())).containsExactly(AdminPermission.FINANCE);

        String login = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String appToken = "Bearer " + mapper.readTree(login).get("tokens").get("access_token").asText();

        // sem o codigo do 2o fator o painel nao abre
        mvc.perform(get("/admin/debts").header("Authorization", appToken)).andExpect(status().is4xxClientError());

        String verify = mvc.perform(post("/admin/auth/totp/verify").header("Authorization", appToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code() + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String panel = "Bearer " + mapper.readTree(verify).get("access_token").asText();

        mvc.perform(get("/admin/debts").header("Authorization", panel)).andExpect(status().isOk());
        mvc.perform(get("/admin/finance/app-balance").header("Authorization", panel)).andExpect(status().isOk());
        mvc.perform(get("/admin/users").header("Authorization", panel)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/users-admin").header("Authorization", panel)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/app-features").header("Authorization", panel)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("reiniciar acerta a conta (mesmo id, senha e segredo das variaveis, permissoes refeitas) sem duplicar")
    void reseedIsIdempotent() {
        UUID id = users.findByEmail(EMAIL).orElseThrow().getId();
        jdbc.update("INSERT INTO admin_permission (id, user_id, permission) VALUES (?, ?, 'USERS')", UUID.randomUUID(), id);
        jdbc.update("UPDATE admin_totp SET failed_attempts = 3 WHERE user_id = ?", id);

        assertThat(seeder.seed()).isEqualTo(id);
        assertThat(permissions.permissionsOf(id)).containsExactly(AdminPermission.FINANCE);
        assertThat(totps.findById(id).orElseThrow().getFailedAttempts()).isZero();
        assertThat(encoder.matches(PASSWORD, users.findByEmail(EMAIL).orElseThrow().getPassword())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM base_user WHERE email = ?", Integer.class, EMAIL)).isEqualTo(1);
    }

    @Test
    @DisplayName("fora do staging (sem a trava) nada acontece, mesmo com as variaveis; sem as variaveis tambem nao")
    void onlyWithTheStagingLock() {
        TestAdminSeeder prod = new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                false, "outra-conta@example.com", PASSWORD, SECRET, "FINANCE");
        assertThat(prod.seed()).isNull();
        TestAdminSeeder noVars = new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                true, "outra-conta@example.com", "", "", "FINANCE");
        assertThat(noVars.seed()).isNull();
        assertThat(users.findByEmail("outra-conta@example.com")).isEmpty();
    }

    @Test
    @DisplayName("recusa: e-mail de verdade, segredo curto e lista de permissoes vazia (vazia seria o dono)")
    void refusesUnsafeConfig() {
        assertThatThrownBy(() -> new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                true, "alguem@gmail.com", PASSWORD, SECRET, "FINANCE").seed()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                true, "outra-conta@example.com", PASSWORD, "JBSWY3DP", "FINANCE").seed()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                true, "outra-conta@example.com", PASSWORD, SECRET, " , ").seed()).isInstanceOf(IllegalStateException.class);
        assertThat(users.findByEmail("outra-conta@example.com")).isEmpty();
        assertThat(users.findByEmail("alguem@gmail.com")).isEmpty();
    }

    @Test
    @DisplayName("DEC-468: OWNER faz o dono (nenhuma permissao listada), que abre todas as areas, inclusive Acessos")
    void ownerKeywordMakesTheOwner() throws Exception {
        UUID id = new TestAdminSeeder(users, totps, permissions, encoder, jdbc,
                true, EMAIL, PASSWORD, SECRET, "OWNER").seed();
        try {
            assertThat(permissions.permissionsOf(id)).isEmpty();
            String panel = panelToken();
            mvc.perform(get("/admin/users").header("Authorization", panel)).andExpect(status().isOk());
            mvc.perform(get("/admin/users-admin").header("Authorization", panel)).andExpect(status().isOk());
            mvc.perform(get("/admin/campaigns").header("Authorization", panel)).andExpect(status().isOk());
        } finally {
            seeder.seed(); // volta ao convidado FINANCE dos outros testes
        }
    }

    private String panelToken() throws Exception {
        String login = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String appToken = "Bearer " + mapper.readTree(login).get("tokens").get("access_token").asText();
        String verify = mvc.perform(post("/admin/auth/totp/verify").header("Authorization", appToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code() + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + mapper.readTree(verify).get("access_token").asText();
    }

    @Test
    @DisplayName("so o application-staging.properties tem a trava; a producao e a base nao")
    void onlyStagingFileAllows() throws Exception {
        Properties staging = new Properties();
        Properties prod = new Properties();
        Properties base = new Properties();
        staging.load(getClass().getResourceAsStream("/config/application-staging.properties"));
        prod.load(getClass().getResourceAsStream("/config/application-prod.properties"));
        base.load(getClass().getResourceAsStream("/config/application.properties"));
        assertThat(staging.getProperty("vupth.test-admin.allowed")).isEqualTo("true");
        assertThat(prod.getProperty("vupth.test-admin.allowed")).isNull();
        assertThat(base.getProperty("vupth.test-admin.allowed")).isNull();
        assertThat(staging.getProperty("vupth.test-admin.permissions")).isEqualTo("OWNER");
        assertThat(prod.getProperty("vupth.test-admin.permissions")).isNull();
    }

    private static String code() throws Exception {
        var generator = new TimeBasedOneTimePasswordGenerator();
        return String.format("%06d", generator.generateOneTimePassword(
                new SecretKeySpec(AdminTotpService.fromBase32(SECRET), generator.getAlgorithm()), Instant.now()));
    }
}
