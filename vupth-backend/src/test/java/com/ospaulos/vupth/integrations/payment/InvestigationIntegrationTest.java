package com.ospaulos.vupth.integrations.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.domain.admin.model.AdminPermission;
import com.ospaulos.vupth.domain.admin.model.AdminPermissionGrant;
import com.ospaulos.vupth.domain.admin.repository.AdminPermissionRepository;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** eventos-para-investigar (DEC-416), com o banco: a consulta, a permissao e a marcacao. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InvestigationIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminPermissionRepository permissions;

    @Test
    @DisplayName("so ADMIN; lista o aviso do Asaas, marca como resolvido uma vez e some das abertas")
    void listAndResolve() throws Exception {
        var admin = TestUserUtils.registerAndLoginUser(mvc, mapper, new Faker());
        mvc.perform(get("/admin/investigate").header("Authorization", admin.token())).andExpect(status().isForbidden());
        BaseUser base = users.findById(UUID.fromString(admin.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        users.save(base);

        String payment = "pay_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO asaas_event (id, event_id, event, payment_id, value, received_at) "
                + "VALUES (?, ?, 'PAYMENT_CHARGEBACK_REQUESTED', ?, 32.90, now())", UUID.randomUUID(), payment + "-evt", payment);

        mvc.perform(get("/admin/investigate?type=CHARGEBACK&status=OPEN&size=100").header("Authorization", admin.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.payment_id == '" + payment + "')].amount").value(32.9));
        String body = "{\"type\":\"CHARGEBACK\",\"payment_id\":\"" + payment + "\",\"note\":\"visto\"}";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/admin/investigate/resolve").contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", admin.token()).content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RESOLVED"))
                    .andExpect(jsonPath("$.note").value("visto"));
        }
        mvc.perform(get("/admin/investigate?status=OPEN&size=100").header("Authorization", admin.token()))
                .andExpect(jsonPath("$.items[?(@.payment_id == '" + payment + "')]").isEmpty());
        mvc.perform(post("/admin/investigate/resolve").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", admin.token()).content("{\"type\":\"PAID_TWICE\",\"payment_id\":\"" + payment + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INVESTIGATION_NOT_FOUND"));
        mvc.perform(post("/admin/investigate/resolve").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", admin.token()).content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    /** Usuario do painel que so abre o que a permissao cobre. */
    private TestUserUtils.UserAuthAndToken panelUser(AdminPermission permission) throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, new Faker());
        BaseUser base = users.findById(UUID.fromString(user.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        users.save(base);
        AdminPermissionGrant grant = new AdminPermissionGrant();
        grant.setId(UUID.randomUUID());
        grant.setUserId(base.getId());
        grant.setPermission(permission);
        permissions.save(grant);
        return user;
    }

    @Test
    @DisplayName("DEC-422: o FINANCE le e marca como resolvido; outra permissao segue 403")
    void financeReadsAndResolves() throws Exception {
        var finance = panelUser(AdminPermission.FINANCE);
        String payment = "pay_" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO asaas_event (id, event_id, event, payment_id, value, received_at) "
                + "VALUES (?, ?, 'PAYMENT_CHARGEBACK_REQUESTED', ?, 32.90, now())", UUID.randomUUID(), payment + "-evt", payment);
        String body = "{\"type\":\"CHARGEBACK\",\"payment_id\":\"" + payment + "\"}";

        mvc.perform(get("/admin/investigate?type=CHARGEBACK&status=OPEN&size=100").header("Authorization", finance.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.payment_id == '" + payment + "')]").isNotEmpty());
        mvc.perform(post("/admin/investigate/resolve").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", finance.token()).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        var alerts = panelUser(AdminPermission.ALERTS);
        mvc.perform(get("/admin/investigate").header("Authorization", alerts.token())).andExpect(status().isForbidden());
        mvc.perform(post("/admin/investigate/resolve").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", alerts.token()).content(body))
                .andExpect(status().isForbidden());
    }
}
