package com.ospaulos.vupth.integrations.pricepolicy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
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

import java.math.BigDecimal;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * aviso-de-preco-7-dias (DEC-414). Nao publica a politica de verdade aqui: usa a conta ativa de um profissional so deste teste.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PricePolicyIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    @Autowired com.ospaulos.vupth.domain.pricepolicy.service.PricePolicyService service;
    @Autowired com.ospaulos.vupth.infrastructure.asaas.AsaasProperties asaas;

    @Test
    @DisplayName("DEC-414: conta ativa abre o aviso do servico antigo; nada bloqueia; na data X o preco novo entra e ele recebe o mesmo")
    void noticeFromActiveAccountToTheNewPrice() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), estab.id(), "Dono Profissional");
        TestUserUtils.createServiceItem(mvc, mapper, estab.id(), owner.token(), ServiceItemType.CORTE_MAQUINA, "Corte",
                BigDecimal.valueOf(30));
        UUID proId = UUID.fromString(owner.id());
        // servico antigo: sem o "voce recebe"
        jdbc.update("UPDATE service_item SET price = 30.00, pro_receives = NULL, base_price = NULL WHERE professional_id = ?", proId);

        mvc.perform(get("/professional/me/price-policy").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged").value(true))
                .andExpect(jsonPath("$.changes").isEmpty());

        jdbc.update("INSERT INTO payment_account (user_id, provider, provider_account_id, wallet_id, mode, status, accept_version, "
                + "accepted_at, test, created_at) VALUES (?, 'ASAAS', 'acc_preco', 'wallet_preco', ?, 'ACTIVE', 'v1', now(), true, now())",
                proId, asaas.mode());
        service.onAccountActive(new com.ospaulos.vupth.domain.payment.PaymentAccountActivatedEvent(proId));

        mvc.perform(get("/professional/me/price-policy").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged").value(false))
                .andExpect(jsonPath("$.blocked").value(false))
                .andExpect(jsonPath("$.deadline_at").isNotEmpty())
                .andExpect(jsonPath("$.changes[0].old_price").value(30.0))
                .andExpect(jsonPath("$.changes[0].new_price").value(32.9))
                .andExpect(jsonPath("$.changes[0].pro_receives").value(30.0));
        mvc.perform(patch("/professional/me/accepting-new").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", owner.token()).content("{\"value\":true}"))
                .andExpect(status().isOk());

        mvc.perform(post("/professional/me/price-policy/ack").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", owner.token()).content("{\"version\":999999}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRICE_POLICY_NOT_FOUND"));
        mvc.perform(post("/professional/me/price-policy/ack").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", owner.token()).content("{}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/professional/me/price-policy/ack").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", owner.token()).content("{\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledged").value(true))
                .andExpect(jsonPath("$.changes[0].new_price").value(32.9));

        service.applyDue(); // antes da data X nada muda
        org.assertj.core.api.Assertions.assertThat(priceOf(proId)).isEqualByComparingTo("30.00");
        jdbc.update("UPDATE price_change_notice SET applies_at = now() - interval '1 minute' WHERE professional_id = ?", proId);
        service.applyDue();
        org.assertj.core.api.Assertions.assertThat(priceOf(proId)).isEqualByComparingTo("32.90");
        mvc.perform(get("/professional/me/price-policy").header("Authorization", owner.token()))
                .andExpect(jsonPath("$.acknowledged").value(true))
                .andExpect(jsonPath("$.changes").isEmpty());
        jdbc.update("DELETE FROM payment_account WHERE user_id = ?", proId);
    }

    private BigDecimal priceOf(UUID proId) {
        return jdbc.queryForObject("SELECT price FROM service_item WHERE professional_id = ?", BigDecimal.class, proId);
    }

    @Test
    @DisplayName("admin: preview e historico so para ADMIN (403 para os outros); o preview conta o que mudaria sem mudar nada")
    void adminPreviewAndHistory() throws Exception {
        var plain = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(get("/admin/price-policy/preview").header("Authorization", plain.token()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/price-policy").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", plain.token()).content("{\"summary\":\"x\"}"))
                .andExpect(status().isForbidden());

        BaseUser base = userRepository.findById(UUID.fromString(plain.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);

        mvc.perform(get("/admin/price-policy/preview").header("Authorization", plain.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.services_total").isNumber())
                .andExpect(jsonPath("$.services_to_update").isNumber())
                .andExpect(jsonPath("$.legacy_without_split").isNumber())
                .andExpect(jsonPath("$.professionals_to_notify").isNumber())
                .andExpect(jsonPath("$.examples").isArray());
        mvc.perform(get("/admin/price-policy").header("Authorization", plain.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mvc.perform(post("/admin/price-policy").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", plain.token()).content("{\"summary\":\"\"}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
