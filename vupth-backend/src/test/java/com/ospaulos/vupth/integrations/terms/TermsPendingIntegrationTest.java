package com.ospaulos.vupth.integrations.terms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * termos-como-pendencia (DEC-362): sem ler a versao exigida, o servidor recusa com 409 TERMS_NOT_READ o cliente entrar na fila,
 * agendar e pedir; o profissional ir para Trabalhando; e abrir a loja. Depois do "Li", segue o fluxo de sempre.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.terms.required-version=2026-12-11", "vupth.terms.baseline-version=2026-11-15"})
class TermsPendingIntegrationTest {

    private static final String VERSION = "2026-12-11";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired ProfessionalRepository professionalRepository;

    private final Faker faker = new Faker();

    private record Store(TestUserUtils.UserAuthAndToken owner, String estabId, String itemId) {}

    private Store store() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), estab.id(), "Prof Dono");
        TestUserUtils.releaseAgenda(tx, professionalRepository, estab.id());
        var item = TestUserUtils.createServiceItem(mvc, mapper, estab.id(), owner.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        return new Store(owner, estab.id(), item.id());
    }

    private void unread(String userId) {
        jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", UUID.fromString(userId));
    }

    private void read(String token) throws Exception {
        mvc.perform(post("/profile/me/terms-reading").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":\"" + VERSION + "\"}"))
                .andExpect(status().isNoContent());
    }

    private ResultActions json(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String token, String body)
            throws Exception {
        return mvc.perform(b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static void notRead(ResultActions r) throws Exception {
        r.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TERMS_NOT_READ"));
    }

    private static String code(ResultActions r) throws Exception {
        String body = r.andReturn().getResponse().getContentAsString();
        return body.contains("\"code\"") ? new org.json.JSONObject(body).optString("code") : "";
    }

    @Test
    @DisplayName("cliente sem leitura: fila, agendamento e pedido dao 409 TERMS_NOT_READ; depois do Li, o pedido passa")
    void clientBlockedUntilRead() throws Exception {
        Store s = store();
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        unread(client.id());
        String pro = s.owner().id();

        notRead(json(post("/attendances"), client.token(), "{\"professionalId\":\"" + pro + "\",\"establishmentId\":\"" + s.estabId()
                + "\",\"serviceItemIds\":[\"" + s.itemId() + "\"]}"));
        notRead(json(post("/attendances/intentions"), client.token(), "{\"professionalId\":\"" + pro + "\",\"serviceItemIds\":[\""
                + s.itemId() + "\"],\"desiredTime\":\"" + OffsetDateTime.now().plusDays(1) + "\"}"));
        String cut = "{\"professionalId\":\"" + pro + "\",\"establishmentId\":\"" + s.estabId() + "\",\"serviceItemIds\":[\""
                + s.itemId() + "\"]}";
        notRead(json(post("/attendances/cut-requests"), client.token(), cut));

        read(client.token());
        assertThat(code(json(post("/attendances/cut-requests"), client.token(), cut))).isNotEqualTo("TERMS_NOT_READ");
    }

    @Test
    @DisplayName("dono-profissional sem leitura: Trabalhando e abrir a loja dao 409 TERMS_NOT_READ; Fora segue livre; depois do Li, vai")
    void professionalAndOwnerBlockedUntilRead() throws Exception {
        Store s = store();
        unread(s.owner().id());

        notRead(json(patch("/professional/me/status"), s.owner().token(), "{\"status\":\"WORKING\"}"));
        notRead(json(patch("/establishment/" + s.estabId() + "/open-status"), s.owner().token(), "{\"openStatus\":\"OPEN\"}"));
        json(patch("/professional/me/status"), s.owner().token(), "{\"status\":\"OFF\"}").andExpect(status().isOk());

        read(s.owner().token());
        json(patch("/professional/me/status"), s.owner().token(), "{\"status\":\"WORKING\"}").andExpect(status().isOk());
    }
}
