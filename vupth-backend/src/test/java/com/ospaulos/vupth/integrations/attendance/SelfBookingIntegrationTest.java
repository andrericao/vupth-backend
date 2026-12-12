package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.attendance.dto.request.CreateIntentionRequest;
import com.ospaulos.vupth.api.attendance.dto.request.CutRequestRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * sem-agendar-consigo-mesmo (André, 01/12): quem marca sendo o próprio profissional escolhido leva
 * 422 SELF_BOOKING_NOT_ALLOWED na fila, na intenção e no pedido de corte. Outro profissional não cai nessa regra.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SelfBookingIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private final Faker faker = new Faker();

    private ResultActions enterQueue(String token, UUID professionalId) throws Exception {
        AttendanceRequest request = new AttendanceRequest(professionalId, UUID.randomUUID(), UUID.randomUUID(),
                List.of(UUID.randomUUID()), AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 30, OffsetDateTime.now(), null);
        return mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(mapper.writeValueAsString(request)));
    }

    private ResultActions intention(String token, UUID professionalId) throws Exception {
        return mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token)
                .content(mapper.writeValueAsString(new CreateIntentionRequest(
                        professionalId, List.of(UUID.randomUUID()), OffsetDateTime.now().plusDays(1)))));
    }

    private ResultActions cutRequest(String token, UUID professionalId) throws Exception {
        return mvc.perform(post("/attendances/cut-requests").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token)
                .content(mapper.writeValueAsString(new CutRequestRequest(
                        professionalId, UUID.randomUUID(), List.of(UUID.randomUUID())))));
    }

    private void assertSelfBooking(ResultActions r) throws Exception {
        r.andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SELF_BOOKING_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value(
                        "Você não pode marcar um horário com você mesmo. Escolha outro profissional."));
    }

    private void assertNotSelfBooking(ResultActions r) throws Exception {
        assertThat(r.andReturn().getResponse().getContentAsString()).doesNotContain("SELF_BOOKING_NOT_ALLOWED");
    }

    @Test
    @DisplayName("o proprio profissional como cliente: fila, intencao e pedido de corte dao 422 SELF_BOOKING_NOT_ALLOWED")
    void selfIsRejected() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        UUID self = UUID.fromString(user.id());

        assertSelfBooking(enterQueue(user.token(), self));
        assertSelfBooking(intention(user.token(), self));
        assertSelfBooking(cutRequest(user.token(), self));
    }

    @Test
    @DisplayName("outro profissional nao cai na regra")
    void otherProfessionalPasses() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        UUID otherId = UUID.fromString(other.id());

        assertNotSelfBooking(enterQueue(user.token(), otherId));
        assertNotSelfBooking(intention(user.token(), otherId));
        assertNotSelfBooking(cutRequest(user.token(), otherId));
    }
}
