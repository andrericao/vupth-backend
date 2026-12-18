package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * contas-no-fluxo-de-teste (DEC-315): as contas conferidas pelo fluxo HTTP, nas bordas.
 *
 * <ul>
 *   <li>Multa de saida da fila (D4): a tolerancia pela espera na entrada (30 min -> 5 min; 31 -> 10 min) e o valor
 *       pelo tempo que falta (30 -> R$ 5; 31 e 59 -> R$ 3; 60 -> sem multa). O valor que o wait-time mostra
 *       antes da saida e o mesmo que fica gravado.</li>
 *   <li>Taxas (DEC-54 e DEC-91): o servico com "voce recebe" de R$ 30 custa R$ 32,90 (Pix R$ 1,99, app R$ 0,91);
 *       o de R$ 50 passa da virada do cartao e custa R$ 53,90 (cartao R$ 2,11, app R$ 1,79). O atendimento
 *       congela a divisao e as tres partes somam o total.</li>
 * </ul>
 *
 * A isencao do primeiro atendimento (DEC-104) e o cupom tem as contas nos testes proprios
 * ({@code FirstAttendanceExemptionIntegrationTest}, {@code CouponIntegrationTest}); aqui a isencao fica desligada
 * (perfil de teste) para a multa aparecer. Refeicoes removidas: a espera e so a soma dos servicos a frente.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ContasNoFluxoIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired ClientPenaltyEventRepository penaltyEventRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;

    private final Faker faker = new Faker();

    String ownerToken, professionalId, establishmentId;
    UUID min30, min31, min45, min59;

    private record Q(String id, String token, String clientId) {}

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.ownerToken = owner.token();
        this.professionalId = owner.id();
        this.establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, ownerToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerToken, establishmentId, "Contas");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));

        this.min30 = service(ServiceItemType.CORTE_MAQUINA, "30 min", "32.90", "30.00", 30);
        this.min31 = service(ServiceItemType.CORTE_TESOURA, "31 min", "32.90", "30.00", 31);
        this.min45 = service(ServiceItemType.BARBA, "45 min", "32.90", "30.00", 45);
        this.min59 = service(ServiceItemType.SOBRANCELHA, "59 min", "32.90", "30.00", 59);
    }

    @AfterEach
    void clearQueue() {
        penaltyEventRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    // ── helpers ─────────────────────────────────────────────────

    private MvcResult postService(ServiceItemType type, String name, String price, String pro, int minutes)
            throws Exception {
        var request = new ServiceItemRequest(UUID.fromString(establishmentId), type, name, new BigDecimal(price),
                minutes, new BigDecimal(price), true, new BigDecimal(pro), new BigDecimal(pro));
        return mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", ownerToken)
                        .content(mapper.writeValueAsString(request)))
                .andReturn();
    }

    private UUID service(ServiceItemType type, String name, String price, String pro, int minutes) throws Exception {
        MvcResult r = postService(type, name, price, pro, minutes);
        assertThat(r.getResponse().getStatus()).as("servico " + name).isEqualTo(201);
        return UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id"));
    }

    private Q walkin(UUID serviceId) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var request = new AttendanceRequest(UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(serviceId), AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 30, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token())
                        .content(mapper.writeValueAsString(request)))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as("walk-in criado").isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), client.token(), client.id());
    }

    private JSONObject waitTime(Q q) throws Exception {
        MvcResult r = mvc.perform(get("/client-queue/{attendanceId}/wait-time", q.id())
                        .param("clientId", q.clientId())
                        .header("Authorization", q.token()))
                .andExpect(status().isOk())
                .andReturn();
        return new JSONObject(r.getResponse().getContentAsString());
    }

    /** Minutos de saida gratuita que o wait-time anuncia (arredondado: a chamada leva alguns ms). */
    private long toleranceMinutes(JSONObject wait) throws Exception {
        OffsetDateTime until = OffsetDateTime.parse(wait.getString("toleranceUntil"));
        return Math.round(java.time.Duration.between(OffsetDateTime.now(), until).toSeconds() / 60.0);
    }

    private void expireTolerance(Q q) {
        var attendance = attendanceRepository.findById(UUID.fromString(q.id())).orElseThrow();
        attendance.setToleranceUntil(OffsetDateTime.now().minusMinutes(1));
        attendanceRepository.save(attendance);
    }

    private BigDecimal shown(Q q) throws Exception {
        return new BigDecimal(waitTime(q).get("exitPenaltyValue").toString());
    }

    private List<ClientPenaltyEvent> leave(Q q) throws Exception {
        mvc.perform(delete("/attendances/{id}/leave-queue", q.id())
                        .param("acknowledgedPenalty", "5.00")
                        .header("Authorization", q.token()))
                .andExpect(status().isOk());
        return penaltyEventRepository.findByClientIdOrderByCreatedAtDesc(UUID.fromString(q.clientId()));
    }

    /** Um a frente com o servico dado; o segundo (o testado) espera exatamente a duracao dele. */
    private Q behind(UUID ahead) throws Exception {
        walkin(ahead);
        return walkin(min30);
    }

    // ── multa de saida: tolerancia ─────────────────────────────

    @Test
    @Order(10)
    @DisplayName("tolerancia: espera de 30 min na entrada -> 5 min de saida gratuita, e 0.00 dentro dela")
    void tolerance_wait30_fiveMinutes() throws Exception {
        Q q = behind(min30);

        JSONObject wait = waitTime(q);
        assertThat(toleranceMinutes(wait)).isEqualTo(5);
        assertThat(new BigDecimal(wait.get("exitPenaltyValue").toString())).isEqualByComparingTo("0.00");
        assertThat(leave(q)).as("saiu dentro da tolerancia").isEmpty();
    }

    @Test
    @Order(11)
    @DisplayName("tolerancia: espera de 31 min na entrada -> 10 min de saida gratuita")
    void tolerance_wait31_tenMinutes() throws Exception {
        assertThat(toleranceMinutes(waitTime(behind(min31)))).isEqualTo(10);
    }

    @Test
    @Order(12)
    @DisplayName("tolerancia: sozinho na fila (espera 0) -> 5 min")
    void tolerance_alone_fiveMinutes() throws Exception {
        assertThat(toleranceMinutes(waitTime(walkin(min30)))).isEqualTo(5);
    }

    // ── multa de saida: valor pelo tempo que falta ─────────────

    @Test
    @Order(20)
    @DisplayName("valor: faltam 30 min -> R$ 5,00; o wait-time mostra o mesmo valor que fica gravado")
    void amount_remaining30_five() throws Exception {
        Q q = behind(min30);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("5.00");
        List<ClientPenaltyEvent> events = leave(q);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getAmount()).isEqualByComparingTo("5.00");
        assertThat(events.get(0).getEtaMinutes()).isEqualTo(30);
    }

    @Test
    @Order(21)
    @DisplayName("valor: faltam 31 min -> R$ 3,00")
    void amount_remaining31_three() throws Exception {
        Q q = behind(min31);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("3.00");
        assertThat(leave(q).get(0).getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    @Order(22)
    @DisplayName("valor: faltam 45 min -> R$ 3,00")
    void amount_remaining45_three() throws Exception {
        Q q = behind(min45);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("3.00");
        assertThat(leave(q).get(0).getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    @Order(23)
    @DisplayName("valor: faltam 59 min -> R$ 3,00")
    void amount_remaining59_three() throws Exception {
        Q q = behind(min59);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("3.00");
        assertThat(leave(q).get(0).getAmount()).isEqualByComparingTo("3.00");
    }

    @Test
    @Order(24)
    @DisplayName("valor: faltam 60 min (dois de 30 a frente) -> sem multa, mesmo depois da tolerancia")
    void amount_remaining60_free() throws Exception {
        walkin(min30);
        walkin(min30);
        Q q = walkin(min30);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("0.00");
        assertThat(leave(q)).isEmpty();
    }

    @Test
    @Order(25)
    @DisplayName("valor: sozinho na fila (faltam 0 min) depois da tolerancia -> R$ 5,00")
    void amount_alone_five() throws Exception {
        Q q = walkin(min30);
        expireTolerance(q);

        assertThat(shown(q)).isEqualByComparingTo("5.00");
        assertThat(leave(q).get(0).getAmount()).isEqualByComparingTo("5.00");
    }

    // ── taxas ──────────────────────────────────────────────────

    @Test
    @Order(30)
    @DisplayName("taxas: recebe R$ 30 -> R$ 32,90; o atendimento congela 30,00 + Pix 1,99 + app 0,91 = 32,90")
    void fees_pix_frozenOnAttendance() throws Exception {
        walkin(min30);

        JSONObject a = ownerAttendances().getJSONObject(0);
        assertThat(new BigDecimal(a.get("totalValue").toString())).isEqualByComparingTo("32.90");
        assertThat(new BigDecimal(a.get("proReceives").toString())).isEqualByComparingTo("30.00");
        assertThat(new BigDecimal(a.get("intermediaryFee").toString())).isEqualByComparingTo("1.99");
        assertThat(new BigDecimal(a.get("platformFee").toString())).isEqualByComparingTo("0.91");
    }

    @Test
    @Order(31)
    @DisplayName("taxas: recebe R$ 50 passa a virada do cartao -> R$ 53,90 (cartao 2,11, app 1,79); dois servicos somam")
    void fees_card_andSum() throws Exception {
        UUID min50 = service(ServiceItemType.PINTURA, "R$ 50", "53.90", "50.00", 30);
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var request = new AttendanceRequest(UUID.fromString(professionalId), UUID.fromString(establishmentId),
                UUID.fromString(client.id()), List.of(min30, min50), AttendanceStatus.SCHEDULED,
                OffsetDateTime.now(), 60, OffsetDateTime.now(), null);
        mvc.perform(post("/attendances")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token())
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        JSONObject a = ownerAttendances().getJSONObject(0);
        assertThat(new BigDecimal(a.get("totalValue").toString())).isEqualByComparingTo("86.80");
        assertThat(new BigDecimal(a.get("proReceives").toString())).isEqualByComparingTo("80.00");
        assertThat(new BigDecimal(a.get("intermediaryFee").toString())).isEqualByComparingTo("4.10");
        assertThat(new BigDecimal(a.get("platformFee").toString())).isEqualByComparingTo("2.70");
    }

    @Test
    @Order(32)
    @DisplayName("taxas: o X,90 de baixo nao passa na prova real -> recusado (R$ 31,90 para receber R$ 30)")
    void fees_priceBelowProof_rejected() throws Exception {
        assertThat(postService(ServiceItemType.HIDRATACAO, "abaixo", "31.90", "30.00", 30)
                .getResponse().getStatus()).isBetween(400, 499);
        assertThat(postService(ServiceItemType.HIDRATACAO, "abaixo cartao", "52.90", "50.00", 30)
                .getResponse().getStatus()).isBetween(400, 499);
    }

    private JSONArray ownerAttendances() throws Exception {
        MvcResult r = mvc.perform(get("/attendances")
                        .param("establishmentId", establishmentId)
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        JSONArray list = new JSONArray(r.getResponse().getContentAsString());
        assertThat(list.length()).isEqualTo(1);
        return list;
    }
}
