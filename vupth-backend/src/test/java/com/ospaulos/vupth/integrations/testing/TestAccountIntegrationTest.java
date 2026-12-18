package com.ospaulos.vupth.integrations.testing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** conta-de-teste-do-saldo: o que o app mostra para a conta criada e exatamente o gabarito da resposta. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "vupth.test-seed.enabled=true")
class TestAccountIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @SpyBean PaymentGatewayService gateway;

    @Test
    @DisplayName("cria a conta, o Saldo e o Extrato batem com o gabarito, e chamar de novo recria igual")
    void createsAndRecreates() throws Exception {
        String admin = admin();
        JsonNode first = create(admin, "senha-um-123");
        check(first, "senha-um-123");

        JsonNode second = create(admin, "senha-dois-456");
        assertThat(second.get("professional_id").asText()).isNotEqualTo(first.get("professional_id").asText());
        check(second, "senha-dois-456");

        UUID old = UUID.fromString(first.get("professional_id").asText());
        for (String query : new String[]{"SELECT count(*) FROM coupon_credit WHERE beneficiary_id = ?",
                "SELECT count(*) FROM professional_debt WHERE professional_id = ?",
                "SELECT count(*) FROM payment_account WHERE user_id = ?",
                "SELECT count(*) FROM price_change_notice WHERE professional_id = ?",
                "SELECT count(*) FROM establishment WHERE owner_id = ?"}) {
            assertThat(jdbc.queryForObject(query, Integer.class, old)).as(query).isZero();
        }
    }

    @Test
    @DisplayName("recusas: sem ADMIN 403; senha curta ou ausente 4xx; Asaas conectado 409, sem criar nada")
    void refusals() throws Exception {
        var common = TestUserUtils.registerAndLoginUser(mvc, mapper, new Faker());
        mvc.perform(request(common.token(), "{\"password\":\"senha-um-123\"}")).andExpect(status().isForbidden());
        String admin = admin();
        mvc.perform(request(admin, "{\"password\":\"abc\"}")).andExpect(status().is4xxClientError());
        mvc.perform(request(admin, "{}")).andExpect(status().is4xxClientError());

        doReturn(true).when(gateway).connected();
        mvc.perform(request(admin, "{\"password\":\"senha-um-123\"}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TEST_ACCOUNT_ASAAS_CONNECTED"));
    }

    private void check(JsonNode created, String password) throws Exception {
        assertThat(created.toString()).doesNotContain(password);
        JsonNode login = json(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + created.get("email").asText() + "\",\"password\":\"" + password + "\"}")
        ).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        String token = "Bearer " + login.get("tokens").get("access_token").asText();
        JsonNode expected = created.get("expected");

        JsonNode balance = read("/professional/me/balance", token);
        assertThat(money(balance, "balance")).isEqualByComparingTo(money(expected, "balance"));
        assertThat(money(balance, "to_receive")).isEqualByComparingTo(money(expected, "to_receive"));
        assertThat(money(balance, "to_pay")).isEqualByComparingTo(money(expected, "to_pay"));

        JsonNode items = read("/professional/me/statement", token).get("items");
        JsonNode lines = expected.get("statement");
        assertThat(items).hasSize(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            for (Iterator<String> names = lines.get(i).fieldNames(); names.hasNext(); ) {
                String name = names.next();
                assertSame(lines.get(i).get(name), items.get(i).get(name), i + "." + name);
            }
        }

        JsonNode changes = read("/professional/me/price-policy", token).get("changes");
        assertThat(changes).hasSize(1);
        assertThat(created.get("price_changes")).hasSize(1);
        assertThat(changes.get(0).get("name").asText()).isEqualTo("Corte antigo");
        assertThat(money(changes.get(0), "old_price")).isEqualByComparingTo("30.00");
        assertThat(money(changes.get(0), "new_price")).isEqualByComparingTo("32.90");
    }

    private static void assertSame(JsonNode expected, JsonNode actual, String where) {
        assertThat(actual).as(where).isNotNull();
        if (expected.isNumber()) {
            assertThat(actual.decimalValue()).as(where).isEqualByComparingTo(expected.decimalValue());
        } else if (expected.isArray()) {
            assertThat(actual).as(where).hasSize(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                for (Iterator<String> names = expected.get(i).fieldNames(); names.hasNext(); ) {
                    String name = names.next();
                    assertSame(expected.get(i).get(name), actual.get(i).get(name), where + "[" + i + "]." + name);
                }
            }
        } else {
            assertThat(actual).as(where).isEqualTo(expected);
        }
    }

    private static BigDecimal money(JsonNode node, String field) {
        return node.get(field).decimalValue();
    }

    private JsonNode read(String path, String token) throws Exception {
        return json(mvc.perform(get(path).header("Authorization", token)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    /** Sem passar por double: 113.81 tem que chegar como 113.81. */
    private JsonNode json(String body) throws Exception {
        return mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(body);
    }

    private JsonNode create(String admin, String password) throws Exception {
        return json(mvc.perform(request(admin, "{\"password\":\"" + password + "\"}")).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String token, String body) {
        return post("/admin/test-accounts").contentType(MediaType.APPLICATION_JSON).header("Authorization", token).content(body);
    }

    private String admin() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, new Faker());
        BaseUser base = users.findById(UUID.fromString(user.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        users.save(base);
        return user.token();
    }
}
