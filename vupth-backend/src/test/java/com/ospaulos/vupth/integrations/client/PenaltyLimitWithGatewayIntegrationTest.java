package com.ospaulos.vupth.integrations.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Asaas valendo e PAYMENT_MODE ainda em TEST_PIX_TOTAL: quem e barrado pelo limite de multas tem de conseguir pagar (DEC-83 e 85). */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.app-pix.key=+5511988887777", "vupth.payment.mode=TEST_PIX_TOTAL"})
class PenaltyLimitWithGatewayIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired ClientRepository clientRepository;
    @Autowired ClientPenaltyEventRepository penaltyEventRepository;
    @SpyBean PaymentGatewayService gateway;

    private final Faker faker = new Faker();

    private void penalty(UUID clientId, String amount) {
        var client = clientRepository.findById(clientId).orElseThrow();
        penaltyEventRepository.save(new ClientPenaltyEvent(client, PenaltyType.LATE_ARRIVAL, null, 0, new BigDecimal(amount)));
    }

    /** Tenta entrar na fila com uma loja que nao existe: o portao das multas vem antes de qualquer outra regra. */
    private ResultActions enter(String token) throws Exception {
        AttendanceRequest request = new AttendanceRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                List.of(UUID.randomUUID()), AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 30, OffsetDateTime.now(), null);
        return mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(mapper.writeValueAsString(request)));
    }

    private void assertNotBlocked(ResultActions r) throws Exception {
        String body = r.andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("PENALTY_LIMIT_REACHED");
    }

    private ResultActions pay(String token) throws Exception {
        return mvc.perform(post("/clients/me/penalties/pay").header("Authorization", token));
    }

    @Test
    @DisplayName("ligado: 2 multas barram, o Pix da multa sai e a confirmacao libera; desligado: nao barra, e a multa vai no proximo atendimento")
    void blockedClientCanPay() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        UUID clientId = UUID.fromString(client.id());
        penalty(clientId, "5.00");
        penalty(clientId, "3.00");

        doReturn(false).when(gateway).connected();
        assertNotBlocked(enter(client.token()));
        pay(client.token()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PENALTY_PAY_DISABLED"));

        doReturn(true).when(gateway).connected();
        enter(client.token()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PENALTY_LIMIT_REACHED"));
        String paymentId = mapper.readTree(pay(client.token()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(8.00))
                .andReturn().getResponse().getContentAsString()).get("id").asText();

        var admin = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(admin.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        mvc.perform(post("/admin/penalty-payments/{id}/paid", paymentId).header("Authorization", admin.token()))
                .andExpect(status().isOk());
        assertNotBlocked(enter(client.token()));
    }
}
