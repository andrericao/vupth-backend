package com.ospaulos.vupth.integrations.referral;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bonificacao por link, o credito (BAK-9, fatia 2): o cliente entra pelo link do dono que atende, corta, e o
 * Finalizar gera o credito com o valor da campanha; o segundo corte nao gera outro.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReferralCreditIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    private String adminToken() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(user.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        return user.token();
    }

    private String campaign() {
        return String.format("{\"name\":\"Indique e ganhe\",\"type\":\"REFERRAL_BONUS\",\"visibility\":\"PUBLIC\","
                        + "\"value_amount\":5.00,\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"new_clients_only\":true,"
                        + "\"referral_professional_percent\":60,\"referral_owner_percent\":40,"
                        + "\"referral_scope\":\"REFERRER_ESTABLISHMENT\",\"payout_period\":\"MONTHLY\",\"payout_day\":5}",
                OffsetDateTime.now().minusHours(1), OffsetDateTime.now().plusDays(28));
    }

    /** Dois administradores marcam o mesmo premio como pago juntos: um paga, o outro recebe 404, e o historico ganha uma linha so. */
    private void twoAdminsPayOnce(String proId, String campaignId, String admin) throws Exception {
        String other = adminToken();
        jdbc.update("UPDATE referral_credit SET paid_at = NULL WHERE campaign_id = ?", UUID.fromString(campaignId));
        String count = "SELECT count(*) FROM professional_payment WHERE campaign_id = ?";
        Integer before = jdbc.queryForObject(count, Integer.class, UUID.fromString(campaignId));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var taps = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (String token : List.of(admin, other)) {
                taps.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(post("/admin/referrals/payouts/{c}/{u}/paid", campaignId, proId).header("Authorization", token))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            assertThat(List.of(taps.get(0).get(), taps.get(1).get())).containsExactlyInAnyOrder(200, 404);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject(count, Integer.class, UUID.fromString(campaignId))).isEqualTo(before + 1);
    }

    private void cut(String profId, String establishmentId, String clientId, String clientToken, String profToken,
                     List<UUID> items) throws Exception {
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(profId), UUID.fromString(establishmentId),
                UUID.fromString(clientId), items, AttendanceStatus.SCHEDULED, OffsetDateTime.now().plusMinutes(5), 30,
                OffsetDateTime.now());
        String id = new JSONObject(mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        mvc.perform(patch("/attendances/{id}/start", id).header("Authorization", profToken)).andExpect(status().isOk());
        mvc.perform(patch("/attendances/{id}/finish", id).header("Authorization", profToken)).andExpect(status().isOk());
        mvc.perform(post("/attendances/{id}/payment/confirm", id).header("Authorization", profToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("cliente pelo link do dono que atende: o Finalizar credita R$ 5 a ele (DEC-123: quem trouxe o cliente ganha mesmo cortando); o segundo corte nao; o segundo corte nao")
    void creditOnFirstCut() throws Exception {
        String admin = adminToken();
        String campaignId = new JSONObject(mvc.perform(post("/admin/campaigns").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content(campaign()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.referral_scope").value("REFERRER_ESTABLISHMENT"))
                .andReturn().getResponse().getContentAsString()).getString("id");

        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        // DEC-123: o profissional que divulgou o link pode cortar o indicado dele (ganha a bonificacao); so nao pode usar o proprio link
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        var item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        List<UUID> items = List.of(UUID.fromString(item.id()));

        // compartilhe-e-ganhe (DEC-113): so rende premio a campanha em que quem indica entrou (Participar)
        mvc.perform(post("/campaigns/{id}/join", campaignId).header("Authorization", pro.token()))
                .andExpect(status().isCreated());
        String code = new JSONObject(mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).getString("code");
        // campanhas-passadas-paginadas: com page/size vem o "past" (so as encerradas contam); fora da faixa, 422
        mvc.perform(get("/referrals/me").param("page", "0").param("size", "5").header("Authorization", pro.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.past.page").value(0))
                .andExpect(jsonPath("$.past.size").value(5))
                .andExpect(jsonPath("$.past.total").value(0))
                .andExpect(jsonPath("$.past.has_next").value(false))
                .andExpect(jsonPath("$.campaigns[0].campaign_id").value(campaignId.toString()));
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.past").doesNotExist());
        mvc.perform(get("/referrals/me").param("size", "101").header("Authorization", pro.token()))
                .andExpect(status().isUnprocessableEntity());
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(post("/referrals/claim").header("Authorization", client.token())
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}")).andExpect(status().isOk());

        // premio-em-pendentes: antes do corte, a lista vem vazia
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // o cadastro de teste pode vir sem nome: fixa um nome composto para provar que so o primeiro vai na lista
        jdbc.update("UPDATE base_user SET first_name = 'Ana Maria' WHERE id = ?", UUID.fromString(client.id()));
        cut(pro.id(), establishmentId, client.id(), client.token(), pro.token(), items);
        String clientFirst = "Ana";
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].attendance_id").isNotEmpty())
                .andExpect(jsonPath("$[0].campaign_id").value(campaignId))
                .andExpect(jsonPath("$[0].campaign_name").value("Indique e ganhe"))
                .andExpect(jsonPath("$[0].amount").value(5.0))
                .andExpect(jsonPath("$[0].share").value("REFERRER"))
                .andExpect(jsonPath("$[0].status").value("LOCKED"))
                .andExpect(jsonPath("$[0].expected_on").doesNotExist())
                .andExpect(jsonPath("$[0].campaign_starts_at").isNotEmpty())
                .andExpect(jsonPath("$[0].campaign_ends_at").isNotEmpty())
                .andExpect(jsonPath("$[0].client_name").value(clientFirst))
                .andExpect(jsonPath("$[0].finished_at").isNotEmpty())
                .andExpect(jsonPath("$[0].test").value(false));
        // DEC-479: a mesma Bonificacao, ja somada
        mvc.perform(get("/referrals/me/bonus").header("Authorization", pro.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5.0))
                .andExpect(jsonPath("$.open").value(5.0))
                .andExpect(jsonPath("$.pending_release").value(5.0))
                .andExpect(jsonPath("$.to_receive").value(0))
                .andExpect(jsonPath("$.received_in_period").value(0))
                .andExpect(jsonPath("$.campaigns[0].campaign_id").value(campaignId))
                .andExpect(jsonPath("$.campaigns[0].pending_release_count").value(1))
                .andExpect(jsonPath("$.campaigns[0].payments.length()").value(0));
        mvc.perform(get("/referrals/me/bonus").header("Authorization", client.token()))
                .andExpect(jsonPath("$.campaigns.length()").value(0));
        mvc.perform(get("/referrals/me/bonus")).andExpect(status().isUnauthorized());
        // o cliente nao recebeu premio: a lista dele e vazia
        mvc.perform(get("/referrals/me/credits").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.referred_clients").value(1))
                .andExpect(jsonPath("$.credited_clients").value(1))
                .andExpect(jsonPath("$.pending_release").value(5.0))
                .andExpect(jsonPath("$.to_receive").value(0))
                // dinheiro-por-campanha: o mesmo premio aparece na campanha que o gerou
                .andExpect(jsonPath("$.campaigns[0].campaign_id").value(campaignId))
                .andExpect(jsonPath("$.campaigns[0].running").value(true))
                .andExpect(jsonPath("$.campaigns[0].pending_release").value(5.0))
                .andExpect(jsonPath("$.campaigns[0].to_receive").value(0))
                .andExpect(jsonPath("$.campaigns[0].received").value(0));

        cut(pro.id(), establishmentId, client.id(), client.token(), pro.token(), items);
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.credited_clients").value(1))
                .andExpect(jsonPath("$.pending_release").value(5.0));

        // balanco-por-campanha: o premio nasce travado
        mvc.perform(get("/admin/campaigns/balance").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("Indique e ganhe"))
                .andExpect(jsonPath("$[0].credits").value(1))
                .andExpect(jsonPath("$[0].generated").value(5.0))
                .andExpect(jsonPath("$[0].locked").value(5.0))
                .andExpect(jsonPath("$[0].to_pay").value(0))
                .andExpect(jsonPath("$[0].paid").value(0));
        // fora do periodo, a campanha aparece zerada
        mvc.perform(get("/admin/campaigns/balance").param("campaign_id", campaignId)
                        .param("to", OffsetDateTime.now().minusDays(1).toString()).header("Authorization", admin))
                .andExpect(jsonPath("$[0].generated").value(0));

        // DEC-479: os totais das telas do painel, com os mesmos filtros das listas
        totals(admin, "/admin/campaigns/balance/totals", campaignId).andExpect(jsonPath("$.credits").value(1))
                .andExpect(jsonPath("$.generated").value(5.0)).andExpect(jsonPath("$.locked").value(5.0))
                .andExpect(jsonPath("$.to_pay").value(0)).andExpect(jsonPath("$.paid").value(0));
        totals(admin, "/admin/referrals/credits/totals", campaignId).andExpect(jsonPath("$.total").value(5.0))
                .andExpect(jsonPath("$.credits").value(1));
        mvc.perform(get("/admin/referrals/credits/totals").param("person_id", pro.id()).param("status", "PAID").header("Authorization", admin))
                .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.credits").value(0));
        totals(admin, "/admin/referrals/pending-release/totals", campaignId)
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(5.0)))
                .andExpect(jsonPath("$.credits").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        for (String url : List.of("/admin/campaigns/balance/totals", "/admin/referrals/credits/totals", "/admin/referrals/pending-release/totals",
                "/admin/referrals/payments/totals", "/admin/debts/totals")) {
            mvc.perform(get(url).header("Authorization", pro.token())).andExpect(status().isForbidden());
        }

        // lista-de-premios-no-painel: premio a premio, com quem cortou, o indicado e o estado
        mvc.perform(get("/admin/referrals/credits").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].professional_id").value(pro.id()))
                .andExpect(jsonPath("$[0].beneficiary_id").value(pro.id()))
                .andExpect(jsonPath("$[0].client_name").value("Ana"))
                .andExpect(jsonPath("$[0].campaign_name").value("Indique e ganhe"))
                .andExpect(jsonPath("$[0].amount").value(5.0))
                .andExpect(jsonPath("$[0].status").value("LOCKED"))
                .andExpect(jsonPath("$[0].test").value(false));
        mvc.perform(get("/admin/referrals/credits").param("person_id", pro.id()).param("status", "PAID").header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/admin/referrals/credits").param("campaign_id", campaignId)
                        .param("to", OffsetDateTime.now().minusDays(1).toString()).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));

        // premio-de-teste-fora-do-a-pagar: com a marca de teste, aparece na lista e nao soma, nao se libera e nao se paga
        jdbc.update("UPDATE referral_credit SET test = TRUE WHERE campaign_id = ?", UUID.fromString(campaignId));
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].test").value(true));
        mvc.perform(post("/admin/referrals/release").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"campaign_id\":\"" + campaignId + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.pending_release").value(0))
                .andExpect(jsonPath("$.to_receive").value(0));
        mvc.perform(get("/admin/referrals/payouts").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.campaign_id=='" + campaignId + "')]").isEmpty());
        mvc.perform(get("/admin/referrals/credits").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/admin/referrals/credits").param("campaign_id", campaignId).param("include_test", "true")
                        .header("Authorization", admin))
                .andExpect(jsonPath("$[0].test").value(true));
        totals(admin, "/admin/referrals/credits/totals", campaignId).andExpect(jsonPath("$.total").value(0)); // o de teste nunca soma
        mvc.perform(get("/admin/campaigns/balance").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(jsonPath("$[0].credits").value(0))
                .andExpect(jsonPath("$[0].generated").value(0));
        jdbc.update("UPDATE referral_credit SET test = FALSE WHERE campaign_id = ?", UUID.fromString(campaignId));

        // O premio nasce travado: o Andre libera (so entao entra no "a receber" e no painel de pagamentos)
        mvc.perform(post("/admin/referrals/release").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"campaign_id\":\"" + campaignId + "\"}"))
                .andExpect(status().isOk());
        // a resposta se perdeu e o Painel tocou de novo (DEC-488): recusado, e o a receber nao dobra
        mvc.perform(post("/admin/referrals/release").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"campaign_id\":\"" + campaignId + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.pending_release").value(0))
                .andExpect(jsonPath("$.to_receive").value(5.0));
        mvc.perform(get("/admin/campaigns/balance").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(jsonPath("$[0].locked").value(0))
                .andExpect(jsonPath("$[0].to_pay").value(5.0));
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("TO_PAY"))
                .andExpect(jsonPath("$[0].released_at").isNotEmpty())
                .andExpect(jsonPath("$[0].expected_on").value(com.ospaulos.vupth.domain.balance.ProfessionalBalanceService
                        .payoutWednesday(java.time.OffsetDateTime.now()).toString()));

        // O painel ve o que pagar, paga a mao e marca; o "a receber" zera
        String row = "$[?(@.beneficiary_id == '" + pro.id() + "')]";

        // DEC-404: com closed_week, so o ganho ate o domingo passado; o premio de agora fica para a proxima quarta
        mvc.perform(get("/admin/referrals/payouts").param("closed_week", "true").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(row).isEmpty());
        mvc.perform(post("/admin/referrals/payouts/{u}/paid", pro.id()).param("closed_week", "true").header("Authorization", admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REFERRAL_NOTHING_TO_PAY"));
        jdbc.update("UPDATE referral_credit SET created_at = created_at - INTERVAL '8 days' WHERE campaign_id = ?",
                UUID.fromString(campaignId));
        mvc.perform(get("/admin/referrals/payouts").param("closed_week", "true").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(row + ".amount").value(5.0));
        String payouts = mvc.perform(get("/admin/referrals/payouts").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(row + ".amount").value(5.0))
                .andExpect(jsonPath(row + ".payout_period").value("MONTHLY"))
                .andReturn().getResponse().getContentAsString();
        String payoutCampaignId = com.jayway.jsonpath.JsonPath.<List<String>>read(payouts, row + ".campaign_id").get(0);
        // DEC-479: os totais somam as mesmas linhas; valor diferente do mostrado e recusado e nada fica gravado
        String owed = "$.beneficiaries[?(@.beneficiary_id == '" + pro.id() + "')]";
        mvc.perform(get("/admin/referrals/payouts/totals").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath(owed + ".total").value(5.0))
                .andExpect(jsonPath(owed + ".credits").value(1));
        mvc.perform(get("/admin/referrals/payouts/totals").header("Authorization", pro.token())).andExpect(status().isForbidden());
        for (String url : List.of("/admin/referrals/payouts/" + payoutCampaignId + "/" + pro.id() + "/paid",
                "/admin/referrals/payouts/" + pro.id() + "/paid")) {
            mvc.perform(post(url).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content("{\"expected_amount\":4.99}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAYOUT_AMOUNT_CHANGED"));
        }
        mvc.perform(get("/admin/referrals/payouts").header("Authorization", admin)).andExpect(jsonPath(row + ".amount").value(5.0));
        mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id()).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/admin/referrals/payouts/{c}/{u}/paid", payoutCampaignId, pro.id()).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"PIX E123\",\"expected_amount\":5.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paid_credits").value(1))
                .andExpect(jsonPath("$.amount").value(5.0));
        mvc.perform(post("/admin/referrals/payouts/{c}/{u}/paid", payoutCampaignId, pro.id()).header("Authorization", admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REFERRAL_NOTHING_TO_PAY"));
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.to_receive").value(0));
        mvc.perform(get("/admin/campaigns/balance").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(jsonPath("$[0].to_pay").value(0))
                .andExpect(jsonPath("$[0].paid").value(5.0))
                .andExpect(jsonPath("$[0].generated").value(5.0));
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(jsonPath("$[0].status").value("PAID"))
                .andExpect(jsonPath("$[0].expected_on").doesNotExist())
                .andExpect(jsonPath("$[0].paid_at").isNotEmpty());
        mvc.perform(get("/referrals/me/credits")).andExpect(status().isUnauthorized());
        // DEC-479: pago, sai do aberto e entra no recebido do periodo e no dia do pagamento
        mvc.perform(get("/referrals/me/bonus").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.open").value(0))
                .andExpect(jsonPath("$.received_in_period").value(5.0))
                .andExpect(jsonPath("$.total").value(5.0))
                .andExpect(jsonPath("$.campaigns[0].received").value(5.0))
                .andExpect(jsonPath("$.campaigns[0].payments[0].amount").value(5.0));
        mvc.perform(get("/referrals/me/bonus").param("dateFrom", "2020-01-01").param("dateTo", "2020-01-31")
                        .header("Authorization", pro.token()))
                .andExpect(jsonPath("$.received_in_period").value(0))
                .andExpect(jsonPath("$.campaigns[0].received").value(5.0));
        mvc.perform(get("/admin/referrals/payouts").header("Authorization", pro.token()))
                .andExpect(status().isForbidden());

        // pagamento-ao-profissional: o historico guarda valor e nota, e o profissional ve o "pago em"
        String history = mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id()).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("PAYMENT"))
                .andExpect(jsonPath("$[0].amount").value(5.0))
                .andExpect(jsonPath("$[0].note").value("PIX E123"))
                .andExpect(jsonPath("$[0].campaign_name").value("Indique e ganhe"))
                .andExpect(jsonPath("$[0].reversed").value(false))
                .andReturn().getResponse().getContentAsString();
        String paymentId = new org.json.JSONArray(history).getJSONObject(0).getString("id");
        mvc.perform(get("/referrals/me/payments").header("Authorization", pro.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].paid_at").isNotEmpty())
                .andExpect(jsonPath("$[0].note").value("PIX E123"));
        String person = "$[?(@.professional_id == '" + pro.id() + "')]";
        mvc.perform(get("/admin/referrals/payments/summary").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath(person + ".to_pay").value(hasItem(0)))
                .andExpect(jsonPath(person + ".paid").value(hasItem(5.0)));

        // historico imutavel: o banco recusa alterar ou apagar a linha
        assertThatThrownBy(() -> jdbc.update("UPDATE professional_payment SET amount = 1 WHERE id = ?", UUID.fromString(paymentId)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM professional_payment WHERE id = ?", UUID.fromString(paymentId)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);

        // o estorno e outra linha, sem motivo nao vale, e o premio volta ao "a pagar"; estornar de novo e 409
        mvc.perform(post("/admin/referrals/payments/{id}/reverse", paymentId).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/admin/referrals/payments/{id}/reverse", paymentId).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"PIX devolvido\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("REVERSAL"))
                .andExpect(jsonPath("$.reversal_of").value(paymentId))
                .andExpect(jsonPath("$.note").value("PIX devolvido"));
        mvc.perform(post("/admin/referrals/payments/{id}/reverse", paymentId).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"de novo\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_ALREADY_REVERSED"));
        mvc.perform(post("/admin/referrals/payments/{id}/reverse", UUID.randomUUID()).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(jsonPath("$.to_receive").value(5.0));
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(jsonPath("$[0].status").value("TO_PAY"));
        mvc.perform(get("/admin/referrals/payments/summary").header("Authorization", admin))
                .andExpect(jsonPath(person + ".to_pay").value(hasItem(5.0)))
                .andExpect(jsonPath(person + ".paid").value(hasItem(0.0)));
        mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id()).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(2));

        // pagar tudo da pessoa quita as campanhas dela pelo valor exato; sem nada aberto, 404 (com o corte de DEC-404: o premio e de 8 dias atras)
        mvc.perform(post("/admin/referrals/payouts/{u}/paid", pro.id()).param("closed_week", "true").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paid_credits").value(1));
        mvc.perform(post("/admin/referrals/payouts/{u}/paid", pro.id()).header("Authorization", admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REFERRAL_NOTHING_TO_PAY"));

        // filtros: por campanha e por periodo
        mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id()).param("campaign_id", campaignId)
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(3));
        mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id()).param("campaign_id", UUID.randomUUID().toString())
                        .header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/admin/referrals/payments").param("professional_id", pro.id())
                        .param("to", OffsetDateTime.now().minusDays(1).toString()).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/admin/referrals/payments/summary").param("campaign_id", campaignId).header("Authorization", admin))
                .andExpect(jsonPath(person + ".to_pay").value(hasItem(0)))
                .andExpect(jsonPath(person + ".paid").value(hasItem(5.0)));
        totals(admin, "/admin/referrals/payments/totals", campaignId).andExpect(jsonPath("$.to_pay").value(0))
                .andExpect(jsonPath("$.paid").value(5.0));
        autoPayoutOnce(pro.id(), campaignId, admin);
        twoAdminsPayOnce(pro.id(), campaignId, admin);
    }

    private org.springframework.test.web.servlet.ResultActions totals(String admin, String url, String campaignId) throws Exception {
        return mvc.perform(get(url).param("campaign_id", campaignId).header("Authorization", admin)).andExpect(status().isOk());
    }

    @Autowired com.ospaulos.vupth.domain.referral.service.AutoPayoutService autoPayout;

    /** DEC-488: recusado, volta ao "a pagar"; o premio da semana corrente nao entra; dois toques juntos mandam um Pix so. */
    private void autoPayoutOnce(String proId, String campaignId, String admin) throws Exception {
        UUID pro = UUID.fromString(proId);
        UUID campaign = UUID.fromString(campaignId);
        String url = "/admin/referrals/payouts/{c}/{u}/pay-auto";
        mvc.perform(post(url, campaignId, proId).header("Authorization", admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYOUT_AUTO_DISABLED"));

        jdbc.update("UPDATE base_user SET pix_key = ?, pix_key_type = 'EMAIL' WHERE id = ?", "pro@vupth.test", pro);
        jdbc.update("UPDATE referral_credit SET paid_at = NULL, created_at = now() WHERE campaign_id = ?", campaign);
        var asaas = org.mockito.Mockito.mock(com.ospaulos.vupth.infrastructure.asaas.AsaasClient.class);
        Object realClient = org.springframework.test.util.ReflectionTestUtils.getField(autoPayout, "asaasClient");
        org.springframework.test.util.ReflectionTestUtils.setField(autoPayout, "asaasClient", asaas);
        org.springframework.test.util.ReflectionTestUtils.setField(autoPayout, "payoutAuto", true);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            mvc.perform(post(url, campaignId, proId).header("Authorization", admin))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("REFERRAL_NOTHING_TO_PAY"));
            jdbc.update("UPDATE referral_credit SET created_at = now() - INTERVAL '8 days' WHERE campaign_id = ?", campaign);

            org.mockito.Mockito.doThrow(new com.ospaulos.vupth.infrastructure.asaas.AsaasException(
                    org.springframework.http.HttpStatus.BAD_GATEWAY, "ASAAS_REJECTED", "saldo", true))
                    .when(asaas).transferPix(any(), any(), any(), any());
            mvc.perform(post(url, campaignId, proId).header("Authorization", admin)).andExpect(status().isBadGateway());
            mvc.perform(get("/admin/referrals/payouts").header("Authorization", admin))
                    .andExpect(jsonPath("$[?(@.beneficiary_id == '" + proId + "')].amount").value(5.0));

            org.mockito.Mockito.reset(asaas);
            org.mockito.Mockito.doAnswer(call -> {
                Thread.sleep(500);
                return "tra_1";
            }).when(asaas).transferPix(any(), any(), any(), any());
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<String> tap = () -> {
                start.await();
                try {
                    return autoPayout.pay(UUID.randomUUID(), campaign, pro).transferId();
                } catch (com.ospaulos.vupth.domain.referral.exception.ReferralException e) {
                    return e.getCode();
                }
            };
            var one = pool.submit(tap);
            var two = pool.submit(tap);
            start.countDown();
            assertThat(List.of(one.get(), two.get())).containsExactlyInAnyOrder("tra_1", "REFERRAL_NOTHING_TO_PAY");
            org.mockito.Mockito.verify(asaas, org.mockito.Mockito.times(1)).transferPix(any(), any(), any(), any());
        } finally {
            pool.shutdownNow();
            org.springframework.test.util.ReflectionTestUtils.setField(autoPayout, "asaasClient", realClient);
            org.springframework.test.util.ReflectionTestUtils.setField(autoPayout, "payoutAuto", false);
        }
    }

    @Test
    @DisplayName("DEC-303: iniciado sem codigo, a bonificacao so nasce quando o cliente confirma, mesmo depois do fim do corte")
    void creditAfterTheClientConfirms() throws Exception {
        String campaignId = new JSONObject(mvc.perform(post("/admin/campaigns").header("Authorization", adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(campaign()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        var item = TestUserUtils.createServiceItem(mvc, mapper, establishmentId, pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        mvc.perform(post("/campaigns/{id}/join", campaignId).header("Authorization", pro.token())).andExpect(status().isCreated());
        String code = new JSONObject(mvc.perform(get("/referrals/me").header("Authorization", pro.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).getString("code");
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(post("/referrals/claim").header("Authorization", client.token())
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}")).andExpect(status().isOk());

        AttendanceRequest request = new AttendanceRequest(UUID.fromString(pro.id()), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(UUID.fromString(item.id())), AttendanceStatus.SCHEDULED,
                OffsetDateTime.now().plusMinutes(5), 30, OffsetDateTime.now());
        String id = new JSONObject(mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token()).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
        mvc.perform(get("/attendances/{id}/start-code", id).header("Authorization", client.token())).andExpect(status().isOk());
        mvc.perform(patch("/attendances/{id}/start", id).header("Authorization", pro.token())
                .contentType(MediaType.APPLICATION_JSON).content("{\"without_code_reason\":\"Cliente sem bateria\"}")).andExpect(status().isOk());
        mvc.perform(patch("/attendances/{id}/finish", id).header("Authorization", pro.token())).andExpect(status().isOk());
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        mvc.perform(post("/attendances/{id}/start-confirmation", id).header("Authorization", client.token())
                .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isNoContent());
        mvc.perform(get("/referrals/me/credits").header("Authorization", pro.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    }
}
