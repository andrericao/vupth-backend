package com.ospaulos.vupth.integrations.timezone;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.CreateIntentionRequest;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** fuso-da-loja (DEC-519), pela rota: o servidor usa o fuso da loja no "hoje", no agendamento perto da meia-noite e na lista por dia. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StoreTimeZoneServerIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired ProfessionalIntervalRepository intervalRepository;

    private final Faker faker = new Faker();
    private String ownerToken, professionalId, establishmentId;
    private List<UUID> services;

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        ownerToken = owner.token();
        professionalId = owner.id();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerToken, establishmentId, "Dono");
        TestUserUtils.releaseAgenda(tx, professionalRepository, establishmentId);
        intervalRepository.deleteAll(intervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        services = List.of(UUID.fromString(TestUserUtils.createServiceItem(mvc, mapper, establishmentId, ownerToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id())); // 30 min
    }

    private void storeAt(String zone, LocalTime opens, LocalTime closes) {
        TestUserUtils.setStatusAndHours(tx, establishmentRepository, establishmentId, OpenStatus.CLOSED, opens, closes);
        jdbc.update("update establishment set time_zone = ? where id = ?", zone, UUID.fromString(establishmentId));
        jdbc.update("delete from attendance_service_item where attendance_id in (select id from attendance where establishment_id = ?)",
                UUID.fromString(establishmentId));
        jdbc.update("delete from attendance where establishment_id = ?", UUID.fromString(establishmentId));
    }

    private JsonNode read(String url) throws Exception {
        return mapper.readTree(mvc.perform(get(url).header("Authorization", ownerToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private int book(OffsetDateTime at, String clientToken) throws Exception {
        return mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", clientToken)
                .content(mapper.writeValueAsString(new CreateIntentionRequest(UUID.fromString(professionalId), services, at))))
                .andReturn().getResponse().getStatus();
    }

    /** 02:30 UTC daqui a 3 dias: 23:30 da vespera em Sao Paulo, 22:30 em Manaus, 21:30 em Rio Branco, 00:30 em Noronha. */
    private static OffsetDateTime nearMidnight() {
        return LocalDate.now(ZoneOffset.UTC).plusDays(3).atTime(2, 30).atOffset(ZoneOffset.UTC);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("o 'hoje' do horario da loja, da agenda do profissional e da agenda publica e o da loja")
    @CsvSource({"America/Sao_Paulo", "America/Manaus", "America/Rio_Branco", "America/Noronha"})
    void today(String zone) throws Exception {
        storeAt(zone, LocalTime.of(8, 0), LocalTime.of(20, 0));
        LocalDate before = LocalDate.now(ZoneId.of(zone));
        String hours = read("/establishment/" + establishmentId + "/hours").at("/upcoming/0/date").asText();
        String mine = read("/professional/" + professionalId + "/hours").at("/upcoming/0/date").asText();
        String agenda = read("/attendances/intentions/professional/" + professionalId).at("/days/0/date").asText();
        LocalDate after = LocalDate.now(ZoneId.of(zone));
        assertThat(List.of(before.toString(), after.toString())).contains(hours, mine, agenda);
    }

    @ParameterizedTest(name = "{0} {1}-{2} -> {3}")
    @DisplayName("agendar as 02:30 UTC: vale o relogio da loja, tambem quando ela abre ou fecha perto da meia-noite")
    @CsvSource({
            "America/Sao_Paulo,  08:00, 23:00, 422", // 23:30, fechada
            "America/Manaus,     08:00, 23:00, 201", // 22:30, cabe ate as 23:00
            "America/Rio_Branco, 08:00, 23:00, 201", // 21:30
            "America/Eirunepe,   08:00, 21:45, 409", // comeca 21:30 e nao cabe ate as 21:45
            "America/Noronha,    08:00, 23:00, 422", // 00:30, fechada
            "America/Sao_Paulo,  18:00, 02:00, 201", // vira a meia-noite
            "America/Noronha,    18:00, 02:00, 201", // 00:30, no expediente da vespera
            "America/Manaus,     08:00, 22:45, 409", // comeca 22:30 e nao cabe ate as 22:45
            "America/Noronha,    00:15, 08:00, 201"})
    void bookNearMidnight(String zone, String opens, String closes, int expected) throws Exception {
        storeAt(zone, LocalTime.parse(opens), LocalTime.parse(closes));
        assertThat(book(nearMidnight(), TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token())).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a marcacao cai no dia da loja, para a loja e para o cliente")
    @CsvSource({"America/Sao_Paulo, -1", "America/Manaus, -1", "America/Rio_Branco, -1", "America/Noronha, 0"})
    void listedInTheStoreDay(String zone, int dayOffset) throws Exception {
        storeAt(zone, LocalTime.MIDNIGHT, LocalTime.MIDNIGHT);
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        OffsetDateTime at = nearMidnight();
        assertThat(book(at, client.token())).isEqualTo(201);
        LocalDate day = at.toLocalDate().plusDays(dayOffset);
        LocalDate other = at.toLocalDate().plusDays(dayOffset == 0 ? -1 : 0);

        assertThat(read("/attendances?establishmentId=" + establishmentId + "&dateFrom=" + day + "&dateTo=" + day)).hasSize(1);
        assertThat(read("/attendances?establishmentId=" + establishmentId + "&dateFrom=" + other + "&dateTo=" + other)).isEmpty();
        for (LocalDate d : List.of(day, other)) {
            JsonNode mine = mapper.readTree(mvc.perform(get("/attendances/client/me?dateFrom=" + d + "&dateTo=" + d)
                            .header("Authorization", client.token()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(mine).as(zone + " " + d).hasSize(d.equals(day) ? 1 : 0);
        }
    }
}
