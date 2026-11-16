package com.ospaulos.vupth.integrations.retention;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceGuestRequest;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.retention.service.DataRetentionService;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * retencao-lgpd-apagar-por-prazo (DEC-221): a Auditoria do Painel sai depois de 6 meses; o atendimento de 7+ anos tem o
 * nome do convidado trocado por texto aleatorio (a linha fica); atendimento com pagamento em aberto espera; rodar de novo
 * nao mexe no que ja saiu.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DataRetentionIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataRetentionService retention;
    @Autowired EstablishmentRepository establishmentRepository;

    private final Faker faker = new Faker();

    private static final String AUDIT = "INSERT INTO admin_audit (id, admin_id, method, path, status, created_at) VALUES (?, ?, 'GET', '/admin/x', 200, ?)";

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private UUID audit(OffsetDateTime at) {
        UUID id = UUID.randomUUID();
        jdbc.update(AUDIT, id, UUID.randomUUID(), Timestamp.from(at.toInstant()));
        return id;
    }

    @Test
    @DisplayName("Auditoria: apaga a de mais de 6 meses e mantem a recente; idempotente")
    void auditSixMonths() {
        UUID old = audit(OffsetDateTime.now().minusMonths(7));
        UUID recent = audit(OffsetDateTime.now().minusMonths(5));

        retention.applyRetention();
        assertThat(count("SELECT count(*) FROM admin_audit WHERE id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM admin_audit WHERE id = ?", recent)).isOne();

        retention.applyRetention();
        assertThat(count("SELECT count(*) FROM admin_audit WHERE id = ?", recent)).isOne();
    }

    @Test
    @DisplayName("Atendimento de 7+ anos: nome do convidado vira texto aleatorio; pagamento em aberto espera; recente fica")
    void attendanceSevenYears() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.openEstablishment(establishmentRepository, estab.id());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), estab.id(), "Pro Retencao");
        var service = TestUserUtils.createServiceItem(mvc, mapper, estab.id(), owner.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));

        String tag = UUID.randomUUID().toString().substring(0, 8);
        String oldName = "Velho " + tag, openName = "Aberto " + tag, recentName = "Recente " + tag;
        for (String name : List.of(oldName, openName, recentName)) {
            mvc.perform(post("/professional-queue/add-quest-attendance")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new AttendanceGuestRequest(
                                    UUID.fromString(estab.id()), UUID.fromString(owner.id()),
                                    List.of(UUID.fromString(service.id())), name))))
                    .andExpect(status().isCreated());
        }
        Timestamp eightYears = Timestamp.from(OffsetDateTime.now().minusYears(8).toInstant());
        jdbc.update("UPDATE attendance SET created_at = ? WHERE guest_name IN (?, ?)", eightYears, oldName, openName);
        // o atendimento nasce com pagamento PENDING: o velho ja foi pago; o "aberto" segue devendo
        jdbc.update("UPDATE attendance SET payment_status = 'PAID' WHERE guest_name = ?", oldName);
        jdbc.update("UPDATE attendance SET payment_status = 'PENDING' WHERE guest_name = ?", openName);

        retention.applyRetention();

        assertThat(count("SELECT count(*) FROM attendance WHERE guest_name = ?", oldName)).isZero();
        List<String> names = jdbc.queryForList("SELECT guest_name FROM attendance WHERE created_at = ? AND guest_name ~ '^[0-9a-f]{12}$'",
                String.class, eightYears);
        assertThat(names).hasSize(1); // a linha ficou, com texto aleatorio
        assertThat(count("SELECT count(*) FROM attendance WHERE guest_name = ?", openName)).isOne(); // pendencia: espera
        assertThat(count("SELECT count(*) FROM attendance WHERE guest_name = ?", recentName)).isOne(); // recente: fica

        retention.applyRetention(); // idempotente: o texto aleatorio nao e trocado de novo
        assertThat(jdbc.queryForList("SELECT guest_name FROM attendance WHERE created_at = ? AND guest_name ~ '^[0-9a-f]{12}$'",
                String.class, eightYears)).isEqualTo(names);
    }
}
