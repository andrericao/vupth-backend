package com.ospaulos.vupth.integrations.campaign;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.campaign.model.*;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /campaigns (DEC-64): a publica aparece sem login; o cupom privado respeita perfil, uma vez e o limite. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CampaignIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CampaignRepository campaignRepository;

    private final Faker faker = new Faker();

    private Campaign campaign(CampaignVisibility visibility, CampaignAudience audience, Integer max) {
        Campaign c = new Campaign();
        c.setId(UUID.randomUUID());
        c.setCode("T" + faker.number().digits(8));
        c.setName("Teste " + c.getCode());
        c.setType(CampaignType.DISCOUNT);
        c.setVisibility(visibility);
        c.setAudience(audience);
        c.setValueAmount(new BigDecimal("5.00"));
        c.setStartsAt(OffsetDateTime.now().minusDays(1));
        c.setEndsAt(OffsetDateTime.now().plusDays(27));
        c.setMaxRedemptions(max);
        return campaignRepository.save(c);
    }

    private org.springframework.test.web.servlet.ResultActions redeem(String token, String code) throws Exception {
        return mvc.perform(post("/campaigns/redeem").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"));
    }

    @Test
    @DisplayName("publica no ar aparece em /campaigns/active sem login; a privada nao")
    void activeIsPublic() throws Exception {
        Campaign pub = campaign(CampaignVisibility.PUBLIC, null, null);
        Campaign priv = campaign(CampaignVisibility.PRIVATE, null, null);

        mvc.perform(get("/campaigns/active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')]", pub.getId()).exists())
                .andExpect(jsonPath("$[?(@.id == '%s')]", priv.getId()).doesNotExist());
    }

    @Test
    @DisplayName("previa do desconto, sem login: preco, desconto e final; a privada so com o codigo; o que nao pode aparecer da o mesmo 404")
    void previewIsPublic() throws Exception {
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        String item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id();
        Campaign pub = campaign(CampaignVisibility.PUBLIC, null, null);
        Campaign priv = campaign(CampaignVisibility.PRIVATE, null, null);
        Campaign forOwners = campaign(CampaignVisibility.PUBLIC, CampaignAudience.OWNER, null);

        var json = mapper.readTree(preview(pub.getId(), item, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.discount").value(5.0))
                .andExpect(jsonPath("$.code").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        assertThat(json.get("price_with_coupon").decimalValue())
                .isEqualByComparingTo(json.get("full_price").decimalValue().subtract(new BigDecimal("5.00")));

        preview(priv.getId(), item, priv.getCode().toLowerCase()).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(priv.getCode()));
        for (var hidden : java.util.List.of(preview(priv.getId(), item, null), preview(priv.getId(), item, "OUTRO"),
                preview(forOwners.getId(), item, null), preview(UUID.randomUUID(), item, null),
                preview(pub.getId(), UUID.randomUUID().toString(), null))) {
            hidden.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CAMPAIGN_NOT_FOUND"));
        }
    }

    private org.springframework.test.web.servlet.ResultActions preview(UUID campaign, String item, String ref) throws Exception {
        var request = get("/campaigns/{id}/preview", campaign).param("service_item_id", item);
        return mvc.perform(ref == null ? request : request.param("ref", ref));
    }

    @Test
    @DisplayName("campanhas-ativas-para-o-client: com login, so as do publico de quem pede (cliente, dono) e as sem publico")
    void activeFiltersByRole() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        Campaign forAll = campaign(CampaignVisibility.PUBLIC, null, null);
        Campaign forClients = campaign(CampaignVisibility.PUBLIC, CampaignAudience.CLIENT, null);
        Campaign forOwners = campaign(CampaignVisibility.PUBLIC, CampaignAudience.OWNER, null);
        Campaign forPros = campaign(CampaignVisibility.PUBLIC, CampaignAudience.PROFESSIONAL, null);
        Campaign privateOne = campaign(CampaignVisibility.PRIVATE, CampaignAudience.CLIENT, null);

        mvc.perform(get("/campaigns/active").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forAll.getId()).exists())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forClients.getId()).exists())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forOwners.getId()).doesNotExist())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forPros.getId()).doesNotExist())
                .andExpect(jsonPath("$[?(@.id == '%s')]", privateOne.getId()).doesNotExist());

        mvc.perform(get("/campaigns/active").header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forAll.getId()).exists())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forOwners.getId()).exists())
                .andExpect(jsonPath("$[?(@.id == '%s')]", forPros.getId()).doesNotExist());

        // sem login continua devolvendo todas as publicas (pagina do suporte)
        mvc.perform(get("/campaigns/active"))
                .andExpect(jsonPath("$[?(@.id == '%s')]", forPros.getId()).exists());
    }

    @Test
    @DisplayName("cupom: aceita (201), de novo 409, perfil errado 403, sem vaga 409 SOLD_OUT, inexistente 404, sem login 401")
    void redeemRules() throws Exception {
        var ana = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var beto = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        Campaign forClients = campaign(CampaignVisibility.PRIVATE, CampaignAudience.CLIENT, 1);
        Campaign forOwners = campaign(CampaignVisibility.PRIVATE, CampaignAudience.OWNER, null);

        redeem(ana.token(), forClients.getCode().toLowerCase())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(forClients.getCode()))
                .andExpect(jsonPath("$.redeemed_at").exists());
        redeem(ana.token(), forClients.getCode())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_ALREADY_REDEEMED"));
        redeem(beto.token(), forClients.getCode())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_SOLD_OUT"));
        redeem(beto.token(), forOwners.getCode())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_NOT_FOR_YOU"));
        redeem(beto.token(), "NAOEXISTE")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_NOT_FOUND"));
        mvc.perform(post("/campaigns/redeem").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"X\"}"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/campaigns/me").header("Authorization", ana.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(forClients.getId().toString()));
    }

    @Test
    @DisplayName("DEC-124: passou do prazo → 409 CAMPAIGN_ENDED (antes da vaga); a lista publica nao mostra encerrada nem esgotada")
    void endedAndSoldOut() throws Exception {
        var ana = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var beto = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        Campaign ended = campaign(CampaignVisibility.PUBLIC, CampaignAudience.CLIENT, 1);
        redeem(ana.token(), ended.getCode()).andExpect(status().isCreated());
        ended.setEndsAt(OffsetDateTime.now().minusMinutes(1));
        campaignRepository.save(ended);

        redeem(beto.token(), ended.getCode())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_ENDED"));
        mvc.perform(post("/campaigns/{id}/join", ended.getId()).header("Authorization", beto.token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_ENDED"));

        Campaign soldOut = campaign(CampaignVisibility.PUBLIC, CampaignAudience.CLIENT, 1);
        redeem(ana.token(), soldOut.getCode()).andExpect(status().isCreated());
        mvc.perform(get("/campaigns/active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')]", soldOut.getId()).doesNotExist())
                .andExpect(jsonPath("$[?(@.id == '%s')]", ended.getId()).doesNotExist());
        redeem(beto.token(), soldOut.getCode())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAMPAIGN_SOLD_OUT"));
    }

    /** FRAQUEZAS F6 (03/11): quatro clientes pedem a ultima vaga ao mesmo tempo; so um leva, os outros recebem CAMPAIGN_SOLD_OUT. */
    @Test
    @DisplayName("F6: corrida na ultima vaga — um 201 e o resto 409, nunca dois cupons numa vaga")
    void lastSlotRace() throws Exception {
        Campaign one = campaign(CampaignVisibility.PRIVATE, CampaignAudience.CLIENT, 1);
        java.util.List<String> tokens = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tokens.add(TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token());
        }
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
        for (String token : tokens) {
            results.add(pool.submit(() -> {
                go.await();
                return redeem(token, one.getCode()).andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        java.util.List<Integer> statuses = new java.util.ArrayList<>();
        for (var f : results) {
            statuses.add(f.get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
        pool.shutdown();
        org.assertj.core.api.Assertions.assertThat(statuses).filteredOn(st -> st == 201).hasSize(1);
        org.assertj.core.api.Assertions.assertThat(statuses).filteredOn(st -> st == 409).hasSize(3);
    }
}
