package com.ospaulos.vupth.integrations.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** cpf-do-cliente (DEC-134, 520, 522, 523): guarda cifrado, diz so se e exigido e se ja ha, e o numero nao vaza em lugar nenhum. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "vupth.security.data-encryption.key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClientCpfIntegrationTest {

    private static final String TYPED = "529.982.247-25";
    private static final String DIGITS = "52998224725";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired EstablishmentRepository establishments;
    @Autowired ProfessionalRepository professionals;
    @Autowired com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository cutRequests;
    @Autowired com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository swapOffers;
    @Autowired com.ospaulos.vupth.domain.attendance.fitin.repository.FitInRequestRepository fitIns;
    @SpyBean PaymentGatewayService gateway;

    private final Faker faker = new Faker();

    /** As entradas com o Asaas desligado passam: o pedido deixado aqui prende o servico, e a limpeza das outras classes falha. */
    @org.junit.jupiter.api.AfterAll
    void clean() {
        fitIns.deleteAll();
        swapOffers.deleteAll();
        cutRequests.deleteAll();
    }

    private ResultActions save(String token, String json) throws Exception {
        return mvc.perform(put("/clients/me/cpf").contentType(MediaType.APPLICATION_JSON).header("Authorization", token).content(json));
    }

    private String stored(String userId) {
        return jdbc.queryForObject("SELECT cpf FROM base_user WHERE id = ?", String.class, UUID.fromString(userId));
    }

    @Test
    @DisplayName("Asaas desligado: opcional; ligado: exigido, com ou sem o CPF guardado")
    void requiredFollowsTheSwitch() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        doReturn(false).when(gateway).clientCpfRequired();
        mvc.perform(get("/clients/me/cpf").header("Authorization", client.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(false))
                .andExpect(jsonPath("$.informed").value(false));

        doReturn(true).when(gateway).clientCpfRequired();
        mvc.perform(get("/clients/me/cpf").header("Authorization", client.token()))
                .andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.informed").value(false));
        save(client.token(), "{\"cpf\":\"" + TYPED + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.informed").value(true));
        mvc.perform(get("/clients/me/cpf").header("Authorization", client.token()))
                .andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.informed").value(true));
    }

    @Test
    @DisplayName("invalido, vazio ou ausente: 422 CPF_INVALID, sem repetir o numero, e o guardado fica como estava")
    void invalid() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        save(client.token(), "{\"cpf\":\"" + TYPED + "\"}").andExpect(status().isOk());
        String before = stored(client.id());
        for (String body : List.of("{\"cpf\":\"529.982.247-26\"}", "{\"cpf\":\"111.111.111-11\"}", "{\"cpf\":\"123\"}",
                "{\"cpf\":\"\"}", "{}")) {
            String answer = save(client.token(), body)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("CPF_INVALID"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(answer).doesNotContain("529.982", "529982", "111.111");
        }
        assertThat(stored(client.id())).isEqualTo(before);
    }

    @Test
    @DisplayName("sem login, 401: o CPF so se le e se grava com a propria conta")
    void needsLogin() throws Exception {
        mvc.perform(get("/clients/me/cpf")).andExpect(status().isUnauthorized());
        mvc.perform(put("/clients/me/cpf").contentType(MediaType.APPLICATION_JSON).content("{\"cpf\":\"" + TYPED + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("vazamento: cifrado no banco; nem o cliente, nem a loja, nem o log veem o numero, inteiro ou mascarado")
    void neverLeaks(CapturedOutput output) throws Exception {
        doReturn(false).when(gateway).clientCpfRequired();
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var store = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), store.id(), "Dono");
        var item = TestUserUtils.createServiceItem(mvc, mapper, store.id(), owner.token(), ServiceItemType.CORTE_MAQUINA, "Corte",
                BigDecimal.valueOf(30));
        TestUserUtils.openEstablishment(establishments, store.id());
        TestUserUtils.startShift(professionals, store.id());

        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        noNumber(save(client.token(), "{\"cpf\":\"" + TYPED + "\"}").andExpect(status().isOk()));
        assertThat(stored(client.id())).startsWith("enc:v1:").doesNotContain(DIGITS);

        noNumber(mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON).header("Authorization", client.token())
                .content("{\"professionalId\":\"" + owner.id() + "\",\"establishmentId\":\"" + store.id()
                        + "\",\"serviceItemIds\":[\"" + item.id() + "\"]}")).andExpect(status().isCreated()));

        for (String url : List.of("/clients/me/cpf", "/clients/" + client.id(), "/attendances/client/me",
                "/attendances?clientId=" + client.id())) {
            noNumber(mvc.perform(get(url).header("Authorization", client.token())).andExpect(status().isOk()));
        }
        for (String url : List.of("/clients/" + client.id(), "/attendances?establishmentId=" + store.id(),
                "/establishment/id/" + store.id() + "/professionals-with-queue")) {
            noNumber(mvc.perform(get(url).header("Authorization", owner.token())).andExpect(status().isOk()));
        }
        assertThat(output.getAll()).doesNotContain(DIGITS, TYPED, "982.247");
    }

    private String codeOf(String url, String token, String body) throws Exception {
        var answer = mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).header("Authorization", token).content(body))
                .andReturn().getResponse();
        String text = answer.getContentAsString();
        return answer.getStatus() + " " + (text.contains("\"code\"") ? new org.json.JSONObject(text).optString("code") : "");
    }

    @Test
    @DisplayName("ligado e sem CPF: fila, agenda, solicitacao, encaixe e troca de fora da fila dao 409 CPF_REQUIRED; com CPF, ou desligado, nao")
    void blockedWithoutCpf() throws Exception {
        doReturn(false).when(gateway).clientCpfRequired();
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var store = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), store.id(), "Dono");
        var item = TestUserUtils.createServiceItem(mvc, mapper, store.id(), owner.token(), ServiceItemType.CORTE_MAQUINA, "Corte",
                BigDecimal.valueOf(30));
        TestUserUtils.openEstablishment(establishments, store.id());
        TestUserUtils.startShift(professionals, store.id());
        String who = "\"professionalId\":\"" + owner.id() + "\",\"establishmentId\":\"" + store.id()
                + "\",\"serviceItemIds\":[\"" + item.id() + "\"]";
        String at = java.time.OffsetDateTime.now().plusHours(2).toString();
        java.util.Map<String, String> entries = java.util.Map.of(
                "/attendances", "{" + who + "}",
                "/attendances/intentions", "{" + who + ",\"desiredTime\":\"" + at + "\"}",
                "/attendances/cut-requests", "{" + who + "}",
                "/swap-offers", "{\"professionalId\":\"" + owner.id() + "\",\"serviceItemIds\":[\"" + item.id()
                        + "\"],\"direction\":\"EARLIER\",\"waitMinutes\":30}",
                "/attendances/fit-in-requests", "{\"professional_id\":\"" + owner.id() + "\",\"service_item_ids\":[\"" + item.id()
                        + "\"],\"ahead_count\":0,\"desired_time\":\"" + at + "\",\"extra\":5}");

        doReturn(true).when(gateway).clientCpfRequired();
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        for (var e : entries.entrySet()) {
            assertThat(codeOf(e.getKey(), client.token(), e.getValue())).as(e.getKey()).isEqualTo("409 CPF_REQUIRED");
        }

        doReturn(false).when(gateway).clientCpfRequired();
        for (var e : entries.entrySet()) {
            var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
            assertThat(codeOf(e.getKey(), other.token(), e.getValue())).as("desligado " + e.getKey()).doesNotContain("CPF_REQUIRED");
        }

        doReturn(true).when(gateway).clientCpfRequired();
        save(client.token(), "{\"cpf\":\"" + TYPED + "\"}").andExpect(status().isOk());
        assertThat(codeOf("/attendances", client.token(), entries.get("/attendances"))).startsWith("201");
    }

    @Test
    @DisplayName("ligado e sem CPF: navega (lista, loja, perfil) sem ser barrado")
    void browsesWithoutCpf() throws Exception {
        doReturn(true).when(gateway).clientCpfRequired();
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        for (String url : List.of("/establishment", "/attendances/client/me", "/clients/me/cpf")) {
            mvc.perform(get(url).header("Authorization", client.token())).andExpect(status().isOk());
        }
    }

    private static void noNumber(ResultActions answer) throws Exception {
        assertThat(answer.andReturn().getResponse().getContentAsString()).doesNotContain(DIGITS, TYPED, "982.247", "enc:v1:");
    }

    /** O banco e um so para a suite, e a chave e so desta classe: sem apagar, a classe seguinte nao le estes usuarios. */
    @AfterAll
    void clearEncrypted() {
        jdbc.update("UPDATE base_user SET cpf = NULL WHERE cpf IS NOT NULL");
        jdbc.update("UPDATE base_user SET phone = NULL WHERE phone LIKE 'enc:v1:%'");
    }
}
