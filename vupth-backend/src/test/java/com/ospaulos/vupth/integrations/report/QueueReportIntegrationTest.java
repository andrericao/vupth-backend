package com.ospaulos.vupth.integrations.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceGuestRequest;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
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
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * dados-da-fila-no-relatorio (DEC-310): GET /professional/me/reports/queue mostra a saida da fila, a resposta a queda brusca e
 * a previsao ao longo do tempo; a posicao some com a exibicao de posicao desligada.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QueueReportIntegrationTest {

    private static final String ROUTE = "/professional/me/reports/queue";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired EstablishmentRepository establishmentRepository;

    private final Faker faker = new Faker();

    private UUID guest(String token, String estab, String pro, String service, String name) throws Exception {
        mvc.perform(post("/professional-queue/add-quest-attendance")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new AttendanceGuestRequest(
                                UUID.fromString(estab), UUID.fromString(pro), List.of(UUID.fromString(service)), name))))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("SELECT id FROM attendance WHERE guest_name = ?", UUID.class, name);
    }

    @Test
    @DisplayName("saida pelo profissional com posicao, queda com resposta e erro da previsao; posicao some com a exibicao desligada")
    void queueReport() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.openEstablishment(establishmentRepository, estab.id());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), estab.id(), "Pro Fila");
        var service = TestUserUtils.createServiceItem(mvc, mapper, estab.id(), owner.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));

        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID first = guest(owner.token(), estab.id(), owner.id(), service.id(), "Primeiro " + tag);
        UUID second = guest(owner.token(), estab.id(), owner.id(), service.id(), "Segundo " + tag);

        // o profissional tira o segundo da fila: saida pelo profissional, na 2a posicao
        mvc.perform(delete("/professional-queue/" + second + "/remove").header("Authorization", owner.token()))
                .andExpect(status().isOk());

        // o primeiro teve uma queda brusca respondida com OK, foi atendido e teve duas previsoes (10 e 2 min de erro)
        OffsetDateTime start = OffsetDateTime.now();
        jdbc.update("UPDATE attendance SET sudden_drop_at = ?, sudden_drop_response = 'OK', status = 'FINISHED', start_time = ? WHERE id = ?",
                Timestamp.from(start.toInstant()), Timestamp.from(start.toInstant()), first);
        jdbc.update("DELETE FROM attendance_estimate WHERE attendance_id = ?", first);
        String est = "INSERT INTO attendance_estimate (id, attendance_id, estimated_start, recorded_at) VALUES (?, ?, ?, ?)";
        jdbc.update(est, UUID.randomUUID(), first, Timestamp.from(start.minusMinutes(10).toInstant()),
                Timestamp.from(start.minusMinutes(30).toInstant()));
        jdbc.update(est, UUID.randomUUID(), first, Timestamp.from(start.plusMinutes(2).toInstant()),
                Timestamp.from(start.minusMinutes(5).toInstant()));

        mvc.perform(get(ROUTE).header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position_shown").value(true))
                .andExpect(jsonPath("$.left.total").value(1))
                .andExpect(jsonPath("$.left.by_professional").value(1))
                .andExpect(jsonPath("$.left.by_client").value(0))
                .andExpect(jsonPath("$.left.items[0].attendance_id").value(second.toString()))
                .andExpect(jsonPath("$.left.items[0].by").value("PROFESSIONAL"))
                .andExpect(jsonPath("$.left.items[0].position").value(2))
                .andExpect(jsonPath("$.sudden_drop.total").value(1))
                .andExpect(jsonPath("$.sudden_drop.responses.OK").value(1))
                .andExpect(jsonPath("$.sudden_drop.responses.NO_RESPONSE").value(0))
                .andExpect(jsonPath("$.forecast.attendances").value(1))
                .andExpect(jsonPath("$.forecast.avg_changes").value(2.0))
                .andExpect(jsonPath("$.forecast.first_error_avg_minutes").value(10.0))
                .andExpect(jsonPath("$.forecast.last_error_avg_minutes").value(2.0));

        jdbc.update("UPDATE professional SET show_position = false WHERE id = ?", UUID.fromString(owner.id()));
        mvc.perform(get(ROUTE).header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.position_shown").value(false))
                .andExpect(jsonPath("$.left.items[0].position").value(nullValue()));

        // fora do periodo: nada
        mvc.perform(get(ROUTE).param("dateFrom", "2020-01-01").param("dateTo", "2020-01-31")
                        .header("Authorization", owner.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.left.total").value(0))
                .andExpect(jsonPath("$.forecast.attendances").value(0))
                .andExpect(jsonPath("$.forecast.first_error_avg_minutes").value(nullValue()));
    }

    @Test
    @DisplayName("sem login: 401")
    void withoutLogin() throws Exception {
        mvc.perform(get(ROUTE)).andExpect(status().isUnauthorized());
    }
}
