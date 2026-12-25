package com.ospaulos.vupth.integrations.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.payment.repository.PaymentAccountRepository;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.referral.model.ProfessionalPayment;
import com.ospaulos.vupth.domain.referral.repository.ProfessionalPaymentRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * transferido-igual-ao-mostrado (DEC-479): o que sai do app (o corpo que chega ao Asaas, num servidor falso) contra o que as rotas
 * respondem, no mesmo teste. O esperado e sempre o valor transferido, lido do pedido, nunca a formula do codigo. O numero no nome de
 * cada teste e o caso da tabela do orquestrador.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ASAAS_API_KEY=chave-de-teste", "ASAAS_WEBHOOK_TOKEN=aviso-de-teste", "vupth.asaas.payout-auto=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransferredEqualsShownIntegrationTest {

    // ─── o Asaas falso: guarda o corpo de cada pedido aceito ───

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<JsonNode> CHARGES = new CopyOnWriteArrayList<>();
    private static final List<JsonNode> TRANSFERS = new CopyOnWriteArrayList<>();
    private static final List<String> REFUNDS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static volatile int refuseWith;
    private static final HttpServer ASAAS = asaas();

    private static HttpServer asaas() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/sandbox/v3/", TransferredEqualsShownIntegrationTest::answer);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void answer(HttpExchange call) throws IOException {
        String path = call.getRequestURI().getPath().substring("/sandbox/v3".length());
        String body = new String(call.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        int n = SEQUENCE.incrementAndGet();
        boolean money = "POST".equals(call.getRequestMethod()) && (path.equals("/payments") || path.equals("/transfers"));
        if (money && refuseWith > 0) {
            reply(call, refuseWith, "{\"errors\":[{\"code\":\"teste\"}]}");
        } else if (path.equals("/accounts")) {
            reply(call, 200, "{\"id\":\"acc_" + n + "\",\"walletId\":\"wallet_" + n + "\"}");
        } else if (path.equals("/customers")) {
            reply(call, 200, "GET".equals(call.getRequestMethod()) ? "{\"data\":[]}" : "{\"id\":\"cus_" + n + "\"}");
        } else if (path.endsWith("/pixQrCode")) {
            reply(call, 200, "{\"payload\":\"000201PIX\",\"encodedImage\":\"img\"}");
        } else if (path.endsWith("/refund")) {
            REFUNDS.add(body);
            reply(call, 200, "{\"status\":\"REFUNDED\"}");
        } else if (path.equals("/payments")) {
            CHARGES.add(JSON.readTree(body));
            reply(call, 200, "{\"id\":\"pay_" + n + "\",\"status\":\"PENDING\",\"billingType\":\"PIX\"}");
        } else if (path.equals("/transfers")) {
            TRANSFERS.add(JSON.readTree(body));
            reply(call, 200, "{\"id\":\"tra_" + n + "\"}");
        } else {
            reply(call, 404, "{}");
        }
    }

    private static void reply(HttpExchange call, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        call.getResponseHeaders().add("Content-Type", "application/json");
        call.sendResponseHeaders(status, bytes.length);
        call.getResponseBody().write(bytes);
        call.close();
    }

    @DynamicPropertySource
    static void asaasUrl(DynamicPropertyRegistry registry) {
        registry.add("ASAAS_BASE_URL", () -> "http://localhost:" + ASAAS.getAddress().getPort() + "/sandbox/v3");
    }

    @AfterAll
    static void stop() {
        ASAAS.stop(0);
    }

    // ─── o app ───

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired CampaignRepository campaignRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired ProfessionalDebtRepository debtRepository;
    @Autowired ClientPenaltyEventRepository penaltyEvents;
    @Autowired com.ospaulos.vupth.domain.client.repository.ClientRepository clientRepository;
    @Autowired PaymentAccountRepository paymentAccounts;
    @Autowired ProfessionalPaymentRepository professionalPayments;
    @Autowired PaymentGatewayService gateway;

    private final Faker faker = new Faker();
    private final LocalDate today = BusinessClock.today();
    private final List<UUID> opened = new ArrayList<>();

    private TestUserUtils.UserAuthAndToken pro;
    private String establishmentId;
    private String admin;

    @BeforeEach
    void shop() throws Exception {
        CHARGES.clear();
        TRANSFERS.clear();
        REFUNDS.clear();
        refuseWith = 0;
        var adminUser = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(adminUser.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        admin = adminUser.token();
        gateway.setConnected(true, UUID.fromString(adminUser.id()));

        pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, pro.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), establishmentId, "Beto");
        ready(pro);
    }

    @AfterEach
    void disconnect() {
        gateway.setConnected(false, null);
        opened.forEach(paymentAccounts::deleteById);
    }

    private void ready(TestUserUtils.UserAuthAndToken who) {
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(professionalIntervalRepository.findByProfessional_Id(UUID.fromString(who.id())));
        jdbc.update("UPDATE base_user SET pix_key = ?, pix_key_type = 'EMAIL' WHERE id = ?", "pro@vupth.test", UUID.fromString(who.id()));
    }

    private void openAccount() throws Exception {
        call(post("/professional/me/payment-account").content("{\"accept\":true,\"accept_version\":\"v1\"}"), pro.token());
        opened.add(UUID.fromString(pro.id()));
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token) throws Exception {
        String body = mvc.perform(request.contentType(MediaType.APPLICATION_JSON).header("Authorization", token))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? mapper.nullNode() : mapper.readTree(body);
    }

    private UUID service(ServiceItemType type, String receives) throws Exception {
        return service(pro, type, receives);
    }

    /** O servico e de quem o cria; o nome nao se repete na loja. */
    private UUID service(TestUserUtils.UserAuthAndToken by, ServiceItemType type, String receives) throws Exception {
        BigDecimal wanted = new BigDecimal(receives);
        BigDecimal price = PriceSplit.clientPriceFor(wanted);
        return UUID.fromString(call(post("/establishment/" + establishmentId + "/service-items")
                .content(mapper.writeValueAsString(new com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest(
                        UUID.fromString(establishmentId), type, type.name() + " " + SEQUENCE.incrementAndGet(), price, 30, price, true, wanted, wanted))), by.token())
                .get("id").asText());
    }

    /** Um corte entrado, iniciado e finalizado pelas rotas; ainda sem pagamento. */
    private String cut(TestUserUtils.UserAuthAndToken client, TestUserUtils.UserAuthAndToken by, UUID coupon, UUID... services) throws Exception {
        // DEC-522: com o Asaas ligado, o cliente informa o CPF antes de entrar na fila
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/clients/me/cpf")
                .content("{\"cpf\":\"529.982.247-25\"}"), client.token());
        String items = String.join("\",\"", java.util.Arrays.stream(services).map(UUID::toString).toList());
        String id = call(post("/attendances").content("{\"professionalId\":\"" + by.id() + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"clientId\":\"" + client.id() + "\",\"serviceItemIds\":[\"" + items + "\"],\"scheduledTime\":\"" + OffsetDateTime.now()
                + "\"" + (coupon == null ? "" : ",\"coupon_campaign_id\":\"" + coupon + "\"") + "}"), client.token()).get("id").asText();
        call(patch("/attendances/{id}/start", id), by.token());
        call(patch("/attendances/{id}/finish", id), by.token());
        return id;
    }

    private TestUserUtils.UserAuthAndToken client() throws Exception {
        return TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
    }

    /** O cliente abre o pagamento: nasce a cobranca. Devolve o corpo que chegou ao Asaas. */
    private JsonNode charge(TestUserUtils.UserAuthAndToken client, String attendanceId) throws Exception {
        int before = CHARGES.size();
        call(get("/attendances/{id}/payment", attendanceId), client.token());
        assertThat(CHARGES).as("uma cobranca so").hasSize(before + 1);
        JsonNode body = CHARGES.get(before);
        assertThat(body.get("externalReference").asText()).isEqualTo(attendanceId);
        return body;
    }

    /** O que vai para a carteira do profissional. */
    private static BigDecimal toWallet(JsonNode charge) {
        assertThat(charge.get("split")).as("divisao na cobranca").hasSize(1);
        return money(charge.get("split").get(0), "fixedValue");
    }

    private void notice(String attendanceId, String event, String state, String eventId) throws Exception {
        String payment = jdbc.queryForObject("SELECT asaas_payment_id FROM attendance WHERE id = ?", String.class, UUID.fromString(attendanceId));
        mvc.perform(post("/webhooks/asaas").contentType(MediaType.APPLICATION_JSON).header("asaas-access-token", "aviso-de-teste")
                        .content("{\"id\":\"" + eventId + "\",\"event\":\"" + event + "\",\"payment\":{\"id\":\"" + payment + "\",\"status\":\""
                                + state + "\",\"billingType\":\"PIX\",\"externalReference\":\"" + attendanceId + "\"}}"))
                .andExpect(status().isOk());
    }

    private void received(String attendanceId) throws Exception {
        notice(attendanceId, "PAYMENT_RECEIVED", "RECEIVED", "evt_" + UUID.randomUUID());
    }

    private static BigDecimal money(JsonNode node, String field) {
        assertThat(node.hasNonNull(field)).as(field + " em " + node).isTrue();
        return node.get(field).decimalValue();
    }

    // ─── o que o Partner mostra ───

    private JsonNode balance(LocalDate from, LocalDate to) throws Exception {
        return call(get("/professional/me/balance").param("dateFrom", from.toString()).param("dateTo", to.toString()), pro.token());
    }

    private List<JsonNode> statement(LocalDate from, LocalDate to) throws Exception {
        JsonNode items = call(get("/professional/me/statement").param("dateFrom", from.toString()).param("dateTo", to.toString())
                .param("size", "100"), pro.token()).get("items");
        return StreamSupport.stream(items.spliterator(), false).toList();
    }

    private List<JsonNode> statement() throws Exception {
        return statement(today, today);
    }

    private JsonNode onlyCut() throws Exception {
        List<JsonNode> lines = statement();
        assertThat(lines).as("uma linha so no extrato").hasSize(1);
        assertThat(lines.get(0).get("type").asText()).isEqualTo("CUT");
        return lines.get(0);
    }

    private JsonNode report() throws Exception {
        return call(get("/professional/me/reports").param("dateFrom", today.toString()).param("dateTo", today.toString()), pro.token());
    }

    private static BigDecimal part(JsonNode line, String type) {
        return StreamSupport.stream(line.get("parts").spliterator(), false).filter(p -> p.get("type").asText().equals(type))
                .map(p -> money(p, "amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal sum(List<JsonNode> nodes, String field) {
        return nodes.stream().map(n -> money(n, field)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ─── split ───

    @Test
    @DisplayName("1: corte simples — a carteira dele, o recebe do relatorio, a linha do extrato e o saldo sao o mesmo valor")
    void simpleCut() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        BigDecimal transferred = toWallet(charge(client, id));
        assertThat(statement()).as("cobranca aberta nao e dinheiro recebido").isEmpty();

        received(id);

        assertThat(transferred).isEqualByComparingTo("30.00");
        assertThat(money(onlyCut(), "amount")).isEqualByComparingTo(transferred);
        assertThat(money(report().get("cuts").get(0), "receives")).isEqualByComparingTo(transferred);
        assertThat(money(balance(today, today), "services")).isEqualByComparingTo(transferred);
    }

    @Test
    @DisplayName("2: valor quebrado e dois servicos — igual ao centavo, e a parte dele mais a do app dao tudo o que o cliente pagou")
    void brokenValues() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "23.47"), service(ServiceItemType.BARBA, "7.13"));
        JsonNode body = charge(client, id);
        received(id);

        BigDecimal transferred = toWallet(body);
        assertThat(transferred).isEqualByComparingTo("30.60");
        JsonNode line = onlyCut();
        assertThat(money(line, "amount")).isEqualByComparingTo(transferred);
        assertThat(money(line, "professional_amount")).isEqualByComparingTo(transferred);
        assertThat(money(line, "paid_amount")).isEqualByComparingTo(money(body, "value"));
        assertThat(money(line, "professional_amount").add(money(line, "app_amount"))).isEqualByComparingTo(money(body, "value"));
    }

    @Test
    @DisplayName("3: com multa do cliente — ele ve e recebe so o servico; a multa e do app")
    void withPenalty() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        BigDecimal withoutFine = money(call(get("/attendances/{id}/payment", id), pro.token()), "amount");
        var fine = new ClientPenaltyEvent(clientRepository.findById(UUID.fromString(client.id())).orElseThrow(), PenaltyType.LATE_ARRIVAL, null, 0, new BigDecimal("5.00"));
        fine.setChargedAttendanceId(UUID.fromString(id));
        penaltyEvents.save(fine);
        JsonNode body = charge(client, id);
        received(id);

        assertThat(money(body, "value")).as("o cliente paga o servico e a multa").isEqualByComparingTo(withoutFine.add(new BigDecimal("5.00")));
        BigDecimal transferred = toWallet(body);
        assertThat(transferred).isEqualByComparingTo("30.00");
        JsonNode line = onlyCut();
        assertThat(money(line, "amount")).isEqualByComparingTo(transferred);
        assertThat(part(line, "PENALTY")).isEqualByComparingTo("5.00");
        assertThat(money(line, "professional_amount")).isEqualByComparingTo(transferred);
        assertThat(money(report().get("cuts").get(0), "receives")).isEqualByComparingTo(transferred);
    }

    @Test
    @DisplayName("4: divida abatida — transferido 23,90; o extrato mostra o abatimento de 5,00 e o liquido 23,90; a divida cai")
    void abatedDebt() throws Exception {
        openAccount();
        UUID proId = UUID.fromString(pro.id());
        debtRepository.save(new ProfessionalDebt(proId, UUID.randomUUID(), new BigDecimal("10.00"), DebtOrigin.PAID_OUTSIDE, false,
                OffsetDateTime.now()));
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "28.90"));
        BigDecimal transferred = toWallet(charge(client, id));
        received(id);

        assertThat(transferred).isEqualByComparingTo("23.90");
        JsonNode line = onlyCut();
        assertThat(money(line, "amount")).isEqualByComparingTo(transferred);
        assertThat(part(line, "SERVICE")).isEqualByComparingTo(transferred);
        assertThat(part(line, "DEBT_ABATEMENT")).isEqualByComparingTo("5.00");
        assertThat(money(balance(today, today), "services")).isEqualByComparingTo(transferred);
        assertThat(money(call(get("/professional/me/debt"), pro.token()), "open_amount")).isEqualByComparingTo("5.00");
        // no relatorio, a parte dele cheia menos o abatido e o que foi transferido
        JsonNode report = report();
        assertThat(money(report.get("cuts").get(0), "receives").subtract(money(report, "pending_debt_total").abs()))
                .isEqualByComparingTo(transferred);
    }

    @Test
    @DisplayName("5: preco alterado depois da cobranca — vale o da cobranca, no transferido e no mostrado")
    void priceChangedAfterCharge() throws Exception {
        openAccount();
        UUID service = service(ServiceItemType.CORTE_MAQUINA, "30.00");
        var client = client();
        String id = cut(client, pro, null, service);
        JsonNode body = charge(client, id);
        assertThat(jdbc.update("UPDATE service_item SET price = 80.90, pro_receives = 75.00, base_price = 75.00 WHERE id = ?", service)).isEqualTo(1);
        received(id);

        assertThat(CHARGES).hasSize(1);
        BigDecimal transferred = toWallet(body);
        JsonNode line = onlyCut();
        assertThat(money(line, "amount")).isEqualByComparingTo(transferred);
        assertThat(money(line, "paid_amount")).isEqualByComparingTo(money(body, "value"));
        assertThat(money(report().get("cuts").get(0), "receives")).isEqualByComparingTo(transferred);
    }

    @Test
    @DisplayName("6: aviso repetido e fora de ordem — uma transferencia, uma linha")
    void repeatedNotices() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        BigDecimal transferred = toWallet(charge(client, id));
        String same = "evt_" + UUID.randomUUID();
        notice(id, "PAYMENT_RECEIVED", "RECEIVED", same);
        notice(id, "PAYMENT_RECEIVED", "RECEIVED", same);
        notice(id, "PAYMENT_CONFIRMED", "CONFIRMED", "evt_" + UUID.randomUUID());
        notice(id, "PAYMENT_RECEIVED", "RECEIVED", "evt_" + UUID.randomUUID());
        call(get("/attendances/{id}/payment", id), client.token());

        assertThat(CHARGES).hasSize(1);
        assertThat(REFUNDS).as("aviso repetido nao estorna").isEmpty();
        assertThat(money(onlyCut(), "amount")).isEqualByComparingTo(transferred);
        assertThat(money(balance(today, today), "services")).isEqualByComparingTo(transferred);
    }

    @Test
    @DisplayName("7: o Asaas recusa ou cai — nada transferido, nada mostrado como recebido")
    void refusedByAsaas() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        for (int failure : new int[]{400, 500}) {
            refuseWith = failure;
            assertThat(call(get("/attendances/{id}/payment", id), client.token()).get("status").asText()).isEqualTo("PENDING");
        }
        assertThat(CHARGES).isEmpty();
        assertThat(statement()).isEmpty();
        assertThat(money(balance(today, today), "balance")).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("8: estorno total — nada fica como recebido, um estorno so, do valor inteiro")
    void fullRefund() throws Exception {
        openAccount();
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        charge(client, id);
        received(id);
        assertThat(money(balance(today, today), "services")).isEqualByComparingTo("30.00");

        call(post("/admin/attendances/{id}/refund", id).content("{\"reason\":\"DISPUTED\"}"), admin);
        notice(id, "PAYMENT_REFUNDED", "REFUNDED", "evt_" + UUID.randomUUID());

        assertThat(REFUNDS).hasSize(1);
        assertThat(mapper.readTree(REFUNDS.get(0)).has("value")).as("sem valor no pedido = estorno total").isFalse();
        // a entrada e a saida se anulam: o saldo do periodo nao conta o que voltou ao cliente
        assertThat(money(balance(today, today), "services")).isEqualByComparingTo("0");
        assertThat(statement().stream().map(l -> l.get("direction").asText().equals("IN") ? money(l, "amount") : money(l, "amount").negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("9: sem conta ativa (DEC-413) — nenhuma cobranca no Asaas; o mostrado e o Pix que o cliente pagou, sem divida")
    void withoutAccount() throws Exception {
        var client = client();
        String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        BigDecimal pix = money(call(get("/attendances/{id}/payment", id), client.token()), "amount");
        call(post("/attendances/{id}/payment/confirm", id).content("{\"method\":\"PIX\"}"), pro.token());

        assertThat(CHARGES).isEmpty();
        assertThat(TRANSFERS).isEmpty();
        JsonNode line = onlyCut();
        assertThat(money(line, "amount")).isEqualByComparingTo(pix);
        assertThat(money(line, "professional_amount")).isEqualByComparingTo(pix);
        assertThat(money(report().get("cuts").get(0), "receives")).isEqualByComparingTo(pix);
        assertThat(money(call(get("/professional/me/debt"), pro.token()), "open_amount")).isEqualByComparingTo("0");
    }

    // ─── cupom ───

    @Test
    @DisplayName("10: cupom — o reembolso transferido e a linha em Servicos, nunca em Bonificacao; com o split, da a parte dele")
    void couponRefund() throws Exception {
        openAccount();
        Campaign coupon = new Campaign();
        coupon.setId(UUID.randomUUID());
        coupon.setCode("C" + faker.number().digits(8));
        coupon.setName("Cupom " + coupon.getCode());
        coupon.setType(com.ospaulos.vupth.domain.campaign.model.CampaignType.DISCOUNT);
        coupon.setVisibility(com.ospaulos.vupth.domain.campaign.model.CampaignVisibility.PRIVATE);
        coupon.setValueAmount(new BigDecimal("10.00"));
        coupon.setBenefitBase(com.ospaulos.vupth.domain.campaign.model.BenefitBase.WITH_FEE);
        coupon.setStartsAt(OffsetDateTime.now().minusDays(1));
        coupon.setEndsAt(OffsetDateTime.now().plusDays(10));
        coupon = campaignRepository.save(coupon);
        var client = client();
        call(post("/campaigns/redeem").content("{\"code\":\"" + coupon.getCode() + "\"}"), client.token());
        String id = cut(client, pro, coupon.getId(), service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        BigDecimal split = toWallet(charge(client, id));
        received(id);
        assertThat(money(onlyCut(), "amount")).isEqualByComparingTo(split);

        jdbc.update("UPDATE coupon_credit SET created_at = created_at - INTERVAL '8 days' WHERE campaign_id = ?", coupon.getId());
        BigDecimal toPay = money(payable(pro), "total");
        payAuto(coupon.getId(), pro);

        BigDecimal refund = money(TRANSFERS.get(0), "value");
        assertThat(TRANSFERS).hasSize(1);
        assertThat(refund).isEqualByComparingTo(toPay);
        assertThat(split.add(refund)).as("split mais reembolso: o que ele estipulou").isEqualByComparingTo("30.00");
        JsonNode line = lines("COUPON_REFUND").get(0);
        assertThat(money(line, "amount")).isEqualByComparingTo(refund);
        assertThat(line.get("origin").asText()).isEqualTo("SERVICE");
        JsonNode balance = balance(today, today);
        assertThat(money(balance, "services")).isEqualByComparingTo(split.add(refund));
        assertThat(money(balance, "bonus")).isEqualByComparingTo("0");
        assertThat(money(bonus(pro), "received_in_period")).isEqualByComparingTo("0");
    }

    // ─── bonificacao ───

    private UUID bonusCampaign(String value) throws Exception {
        return UUID.fromString(call(post("/admin/campaigns").content(String.format("{\"name\":\"Indique %s\",\"type\":\"REFERRAL_BONUS\","
                        + "\"visibility\":\"PUBLIC\",\"value_amount\":%s,\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"new_clients_only\":true,"
                        + "\"referral_professional_percent\":60,\"referral_owner_percent\":40,\"referral_scope\":\"REFERRER_ESTABLISHMENT\","
                        + "\"payout_period\":\"WEEKLY\",\"payout_day\":3}", faker.number().digits(6), value, OffsetDateTime.now().minusHours(1),
                OffsetDateTime.now().plusDays(28))), admin).get("id").asText());
    }

    /** Um cliente novo chega pelo link do dono e corta com {@code by}: nasce o premio da campanha, ja liberado. */
    private void referred(UUID campaign, TestUserUtils.UserAuthAndToken by, UUID service) throws Exception {
        String code = call(get("/referrals/me"), pro.token()).get("code").asText();
        var client = client();
        call(post("/referrals/claim").content("{\"code\":\"" + code + "\",\"campaign_id\":\"" + campaign + "\"}"), client.token());
        String id = cut(client, by, null, service);
        call(post("/attendances/{id}/payment/confirm", id).content("{\"method\":\"PIX\"}"), by.token());
        call(post("/admin/referrals/release").content("{\"campaign_id\":\"" + campaign + "\"}"), admin);
    }

    private void closeWeek(UUID campaign) {
        jdbc.update("UPDATE referral_credit SET created_at = created_at - INTERVAL '8 days' WHERE campaign_id = ?", campaign);
    }

    /** A linha da pessoa no "a pagar" da semana fechada, no Painel. */
    private JsonNode payable(TestUserUtils.UserAuthAndToken who) throws Exception {
        JsonNode rows = call(get("/admin/referrals/payouts/totals").param("closed_week", "true"), admin).get("beneficiaries");
        return StreamSupport.stream(rows.spliterator(), false).filter(r -> r.get("beneficiary_id").asText().equals(who.id()))
                .findFirst().orElseThrow(() -> new AssertionError("nada a pagar para " + who.id()));
    }

    private JsonNode payAuto(UUID campaign, TestUserUtils.UserAuthAndToken who) throws Exception {
        return call(post("/admin/referrals/payouts/{c}/{u}/pay-auto", campaign, who.id()), admin);
    }

    private JsonNode bonus(TestUserUtils.UserAuthAndToken who) throws Exception {
        return call(get("/referrals/me/bonus").param("dateFrom", today.toString()).param("dateTo", today.toString()), who.token());
    }

    private List<JsonNode> lines(String type) throws Exception {
        return statement().stream().filter(l -> l.get("type").asText().equals(type)).toList();
    }

    private void join(UUID campaign) throws Exception {
        call(post("/campaigns/{id}/join", campaign), pro.token());
    }

    @Test
    @DisplayName("11 e 15: semana fechada — a pagar do Painel, Pix enviado e ja recebido sao iguais; pagar de novo nao manda outro Pix")
    void oneCampaign() throws Exception {
        UUID campaign = bonusCampaign("7.10");
        join(campaign);
        referred(campaign, pro, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        closeWeek(campaign);
        BigDecimal toPay = money(payable(pro), "total");
        payAuto(campaign, pro);
        mvc.perform(post("/admin/referrals/payouts/{c}/{u}/pay-auto", campaign, pro.id()).header("Authorization", admin))
                .andExpect(status().isNotFound());
        mvc.perform(post("/admin/referrals/payouts/{c}/{u}/paid", campaign, pro.id()).header("Authorization", admin))
                .andExpect(status().isNotFound());

        assertThat(TRANSFERS).hasSize(1);
        BigDecimal sent = money(TRANSFERS.get(0), "value");
        assertThat(sent).isEqualByComparingTo("7.10");
        assertThat(toPay).isEqualByComparingTo(sent);
        assertThat(lines("BONUS")).hasSize(1);
        assertThat(money(lines("BONUS").get(0), "amount")).isEqualByComparingTo(sent);
        assertThat(money(balance(today, today), "bonus")).isEqualByComparingTo(sent);
        assertThat(money(bonus(pro), "received_in_period")).isEqualByComparingTo(sent);
        assertThat(money(bonus(pro), "open")).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("12: varias campanhas no mesmo pagamento — a soma dos cartoes e o valor registrado como pago")
    void manyCampaigns() throws Exception {
        UUID service = service(ServiceItemType.CORTE_MAQUINA, "30.00");
        for (String value : List.of("7.10", "0.01", "23.90")) {
            UUID campaign = bonusCampaign(value);
            join(campaign);
            referred(campaign, pro, service);
            closeWeek(campaign);
        }
        BigDecimal shown = money(payable(pro), "total");
        JsonNode paid = call(post("/admin/referrals/payouts/{u}/paid", pro.id()).param("closed_week", "true")
                .content("{\"note\":\"PIX 1\",\"expected_amount\":" + shown + "}"), admin);

        BigDecimal registered = money(paid, "amount");
        assertThat(registered).isEqualByComparingTo("31.01");
        assertThat(shown).isEqualByComparingTo(registered);
        JsonNode bonus = bonus(pro);
        List<JsonNode> cards = StreamSupport.stream(bonus.get("campaigns").spliterator(), false).toList();
        assertThat(cards).hasSize(3);
        assertThat(sum(cards, "received_in_period")).isEqualByComparingTo(registered);
        assertThat(money(bonus, "received_in_period")).isEqualByComparingTo(registered);
        assertThat(sum(lines("BONUS"), "amount")).isEqualByComparingTo(registered);
    }

    @Test
    @DisplayName("13: divisao entre profissional e proprietario — cada um ve a sua, e as duas somam o premio da campanha")
    void sharedBonus() throws Exception {
        var other = client();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, other.token(), establishmentId, "Caio");
        ready(other);
        UUID campaign = bonusCampaign("7.11"); // 60% = 4,266: o centavo que sobra nao pode sumir
        join(campaign);
        UUID service = service(other, ServiceItemType.CORTE_MAQUINA, "30.00");
        referred(campaign, other, service);
        closeWeek(campaign);
        for (var who : List.of(pro, other)) {
            BigDecimal toPay = money(payable(who), "total");
            payAuto(campaign, who);
            BigDecimal sent = money(TRANSFERS.get(TRANSFERS.size() - 1), "value");
            assertThat(sent).isEqualByComparingTo(toPay);
            assertThat(money(bonus(who), "received_in_period")).isEqualByComparingTo(sent);
        }
        assertThat(TRANSFERS).hasSize(2);
        assertThat(sum(TRANSFERS, "value")).isEqualByComparingTo("7.11");
        assertThat(money(balance(today, today), "bonus")).as("o dono nao ve a parte do outro").isEqualByComparingTo(money(TRANSFERS.get(0), "value"));
    }

    @Test
    @DisplayName("14: premio ganho depois do domingo — fica em a receber e nao entra na transferencia da semana")
    void afterSunday() throws Exception {
        UUID campaign = bonusCampaign("7.10");
        join(campaign);
        UUID service = service(ServiceItemType.CORTE_MAQUINA, "30.00");
        referred(campaign, pro, service);
        closeWeek(campaign);
        referred(campaign, pro, service);
        BigDecimal toPay = money(payable(pro), "total");
        payAuto(campaign, pro);

        BigDecimal sent = money(TRANSFERS.get(0), "value");
        assertThat(sent).isEqualByComparingTo("7.10");
        assertThat(toPay).isEqualByComparingTo(sent);
        JsonNode bonus = bonus(pro);
        assertThat(money(bonus, "received_in_period")).isEqualByComparingTo(sent);
        assertThat(money(bonus, "to_receive")).as("o desta semana espera a proxima quarta").isEqualByComparingTo("7.10");
    }

    @Test
    @DisplayName("16: o repasse automatico recusado — nenhum Pix, volta a receber e o recebido do periodo e zero")
    void refusedPayout() throws Exception {
        UUID campaign = bonusCampaign("7.10");
        join(campaign);
        referred(campaign, pro, service(ServiceItemType.CORTE_MAQUINA, "30.00"));
        closeWeek(campaign);
        refuseWith = 400;
        mvc.perform(post("/admin/referrals/payouts/{c}/{u}/pay-auto", campaign, pro.id()).header("Authorization", admin))
                .andExpect(status().isBadGateway());

        assertThat(TRANSFERS).isEmpty();
        assertThat(money(balance(today, today), "bonus")).isEqualByComparingTo("0");
        JsonNode bonus = bonus(pro);
        assertThat(money(bonus, "received_in_period")).isEqualByComparingTo("0");
        assertThat(money(bonus, "to_receive")).isEqualByComparingTo("7.10");
        assertThat(money(payable(pro), "total")).isEqualByComparingTo("7.10");

        refuseWith = 0;
        payAuto(campaign, pro);
        assertThat(money(bonus(pro), "received_in_period")).isEqualByComparingTo(money(TRANSFERS.get(0), "value"));
        assertThat(money(balance(today, today), "bonus")).isEqualByComparingTo(money(TRANSFERS.get(0), "value"));
    }

    // ─── total ───

    @Test
    @DisplayName("17: Receita do periodo = Servicos + Bonificacao = o transferido no periodo, em Hoje, 7, 30 e 60 dias, com a virada do dia em Brasilia")
    void periodTotals() throws Exception {
        openAccount();
        Map<LocalDate, BigDecimal> services = new TreeMap<>();
        Map<LocalDate, BigDecimal> bonuses = new TreeMap<>();
        // o primeiro dia de cada periodo as 00:10 (entra) e a vespera as 23:50 (fica de fora); 23:50 aqui ja e o dia seguinte em UTC
        record Moment(int daysAgo, LocalTime at, String receives) {}
        var cuts = List.of(new Moment(0, LocalTime.of(0, 10), "30.00"), new Moment(6, LocalTime.of(0, 10), "23.47"),
                new Moment(7, LocalTime.of(23, 50), "28.90"), new Moment(30, LocalTime.of(23, 50), "40.05"),
                new Moment(59, LocalTime.of(0, 10), "50.00"), new Moment(60, LocalTime.of(23, 50), "35.55"));
        for (Moment m : cuts) {
            var client = client();
            String id = cut(client, pro, null, service(ServiceItemType.CORTE_MAQUINA, m.receives()));
            BigDecimal transferred = toWallet(charge(client, id));
            received(id);
            LocalDate day = today.minusDays(m.daysAgo());
            Timestamp at = Timestamp.from(BusinessClock.at(day, m.at()).toInstant());
            jdbc.update("UPDATE attendance SET scheduled_time = ?, start_time = ?, end_time = ? WHERE id = ?", at, at, at, UUID.fromString(id));
            services.merge(day, transferred, BigDecimal::add);
        }
        UUID campaign = bonusCampaign("5.00");
        for (Moment m : List.of(new Moment(0, LocalTime.of(0, 10), "0.01"), new Moment(1, LocalTime.of(23, 50), "7.10"),
                new Moment(29, LocalTime.of(0, 10), "23.90"), new Moment(60, LocalTime.of(23, 50), "12.34"))) {
            LocalDate day = today.minusDays(m.daysAgo());
            BigDecimal registered = professionalPayments.save(ProfessionalPayment.payment(UUID.fromString(pro.id()), campaign,
                    new BigDecimal(m.receives()), BusinessClock.at(day, m.at()), "PIX", null)).getAmount();
            bonuses.merge(day, registered, BigDecimal::add);
        }

        for (int days : new int[]{1, 7, 30, 60}) {
            LocalDate from = today.minusDays(days - 1L);
            BigDecimal service = transferredSince(services, from);
            BigDecimal bonus = transferredSince(bonuses, from);
            JsonNode shown = balance(from, today);
            assertThat(money(shown, "services")).as("servicos em " + days + " dias").isEqualByComparingTo(service);
            assertThat(money(shown, "bonus")).as("bonificacao em " + days + " dias").isEqualByComparingTo(bonus);
            assertThat(money(shown, "balance")).as("receita em " + days + " dias").isEqualByComparingTo(service.add(bonus));
            assertThat(sum(statement(from, today), "amount")).as("extrato em " + days + " dias").isEqualByComparingTo(service.add(bonus));
        }
    }

    private static BigDecimal transferredSince(Map<LocalDate, BigDecimal> byDay, LocalDate from) {
        return byDay.entrySet().stream().filter(e -> !e.getKey().isBefore(from)).map(Map.Entry::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
