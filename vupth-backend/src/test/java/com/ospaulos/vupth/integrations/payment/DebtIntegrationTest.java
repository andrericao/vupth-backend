package com.ospaulos.vupth.integrations.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.payment.PaymentMethod;
import com.ospaulos.vupth.domain.payment.service.PaymentService;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * divida-por-fora-e-abatimento (DEC-109/115): o Recebi por fora (cartao, dinheiro, nota) deixa o profissional devendo o preco menos o
 * que ele recebe; Pix nao gera; sem a flag do Painel a divida e so teste (ninguem deve); ligada, vira real, e o Painel quita.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DebtIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired PaymentService paymentService;
    @Autowired ProfessionalDebtRepository debtRepository;
    @org.springframework.boot.test.mock.mockito.SpyBean com.ospaulos.vupth.domain.feature.AppFeatureService features;
    /** O codigo do segundo fator e testado em PaymentGatewayIntegrationTest; aqui o assunto e a divida. */
    @org.springframework.boot.test.mock.mockito.SpyBean com.ospaulos.vupth.domain.admin.service.AdminTotpService totp;

    private final Faker faker = new Faker();

    private String ownerToken;
    private String professionalId;
    private String establishmentId;
    private UUID service;

    private void shop() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        ownerToken = owner.token();
        establishmentId = estab.id();
        professionalId = owner.id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, ownerToken, establishmentId, "Dono Profissional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(
                professionalIntervalRepository.findByProfessional_Id(UUID.fromString(professionalId)));
        // servico com a divisao do preco (o profissional recebe R$ 30,00): so assim o corte tem a parte do app que vira divida
        BigDecimal pro = BigDecimal.valueOf(30);
        BigDecimal price = com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit.clientPriceFor(pro);
        String created = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON).header("Authorization", ownerToken)
                        .content(mapper.writeValueAsString(new com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest(
                                UUID.fromString(establishmentId), ServiceItemType.CORTE_MAQUINA, "Corte", price, 30, price,
                                true, pro, pro))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        service = UUID.fromString(mapper.readTree(created).get("id").asText());
    }

    private Attendance finishedAndReceived(PaymentMethod method) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String body = "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"clientId\":\"" + client.id() + "\",\"serviceItemIds\":[\"" + service + "\"],\"scheduledTime\":\""
                + OffsetDateTime.now() + "\"}";
        String created = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token()).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Attendance a = attendanceRepository.findById(UUID.fromString(mapper.readTree(created).get("id").asText())).orElseThrow();
        a.setStatus(AttendanceStatus.FINISHED);
        a.setEndTime(OffsetDateTime.now());
        attendanceRepository.save(a);
        paymentService.confirm(a.getId(), UUID.fromString(professionalId), method);
        return attendanceRepository.findById(a.getId()).orElseThrow();
    }

    private void flag(String adminToken, boolean real) throws Exception {
        org.mockito.Mockito.doNothing().when(totp).requireCode(any(), any());
        mvc.perform(put("/admin/settings/debt").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"real\":" + real + "}").header("Authorization", adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.real").value(real));
    }

    @Test
    @DisplayName("chave de taxa desligada nao gera divida; ligada, o Recebi grava a divida inteira (preco - o que recebe) e o Painel quita")
    void debtLifecycle() throws Exception {
        shop();
        var plain = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        mvc.perform(get("/professional/me/debt").header("Authorization", plain.token())).andExpect(status().isForbidden());
        mvc.perform(put("/admin/settings/debt").contentType(MediaType.APPLICATION_JSON).content("{\"real\":true}")
                .header("Authorization", plain.token())).andExpect(status().isForbidden());

        var admin = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(admin.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        try {
            flag(admin.token(), true);

            // DEC-186: chave de taxa desligada, sem divida em nenhuma forma, nem com a divida real ligada
            Attendance off = finishedAndReceived(PaymentMethod.CARTAO);
            assertThat(debtRepository.existsByAttendanceIdAndOrigin(off.getId(), com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE)).as("chave desligada nao gera divida").isFalse();

            doReturn(true).when(features).isEnabled(eq("profissional_paga_taxa"), any());
            Attendance real = finishedAndReceived(PaymentMethod.DINHEIRO);
            BigDecimal realDebt = real.getTotalValue().subtract(real.getProReceives());
            assertThat(realDebt.signum()).isPositive();
            mvc.perform(get("/professional/me/debt").header("Authorization", ownerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.real").value(true))
                    .andExpect(jsonPath("$.open_amount").value(realDebt.doubleValue()))
                    .andExpect(jsonPath("$.simulated_amount").value(0.0))
                    .andExpect(jsonPath("$.limit").value(25.0))
                    .andExpect(jsonPath("$.items.length()").value(1));
            mvc.perform(get("/admin/debts").header("Authorization", admin.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.professional_id=='" + professionalId + "' && @.simulated==false)]").isNotEmpty());

            // DEC-479: os totais somam as linhas da lista
            String debtRows = mvc.perform(get("/admin/debts").header("Authorization", admin.token())).andReturn().getResponse().getContentAsString();
            String debtTotals = mvc.perform(get("/admin/debts/totals").header("Authorization", admin.token()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            for (boolean simulated : new boolean[]{false, true}) {
                java.util.List<Number> amounts = com.jayway.jsonpath.JsonPath.read(debtRows, "$[?(@.simulated==" + simulated + ")].amount");
                Number total = com.jayway.jsonpath.JsonPath.read(debtTotals, simulated ? "$.simulated" : "$.real");
                assertThat(total.doubleValue()).as("simulada: " + simulated)
                        .isCloseTo(amounts.stream().mapToDouble(Number::doubleValue).sum(), org.assertj.core.data.Offset.offset(0.001));
            }

            mvc.perform(post("/admin/debts/{id}/settle", professionalId).header("Authorization", admin.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.settled_amount").value(realDebt.doubleValue()));
            mvc.perform(get("/professional/me/debt").header("Authorization", ownerToken))
                    .andExpect(jsonPath("$.open_amount").value(0.0));
            // a resposta se perdeu e o Painel tocou de novo (DEC-488): nada a quitar, nada muda
            mvc.perform(post("/admin/debts/{id}/settle", professionalId).header("Authorization", admin.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.settled_amount").value(0));
        } finally {
            org.mockito.Mockito.reset(features);
            flag(admin.token(), false);
        }
    }

    @Autowired com.ospaulos.vupth.domain.debt.service.ProfessionalDebtService debtService;
    @org.springframework.boot.test.mock.mockito.SpyBean com.ospaulos.vupth.infrastructure.asaas.AsaasClient asaas;

    @Test
    @DisplayName("DEC-488: dois estornos ao mesmo tempo devolvem o dinheiro uma vez so; o segundo recebe ALREADY_REFUNDED")
    void simultaneousRefundsMoveTheMoneyOnce() throws Exception {
        shop();
        Attendance paid = finishedAndReceived(PaymentMethod.PIX);
        String charge = "pay_" + UUID.randomUUID();
        paid.setAsaasPaymentId(charge);
        paid.setAsaasStatus("RECEIVED");
        attendanceRepository.save(paid);
        // o Asaas demora: da tempo de o segundo pedido chegar com o primeiro ainda aberto
        org.mockito.Mockito.doAnswer(call -> {
            Thread.sleep(700);
            return "REFUNDED";
        }).when(asaas).refund(charge);

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<String> refund = () -> {
                start.await();
                try {
                    paymentService.refund(paid.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED);
                    return "OK";
                } catch (com.ospaulos.vupth.infrastructure.asaas.AsaasException e) {
                    return e.getCode();
                }
            };
            var one = pool.submit(refund);
            var two = pool.submit(refund);
            start.countDown();
            assertThat(java.util.List.of(one.get(), two.get())).containsExactlyInAnyOrder("OK", "ALREADY_REFUNDED");
        } finally {
            pool.shutdownNow();
        }
        org.mockito.Mockito.verify(asaas, org.mockito.Mockito.times(1)).refund(charge);
        assertThat(attendanceRepository.findById(paid.getId()).orElseThrow().getRefundedAt()).isNotNull();
    }

    private org.springframework.test.web.servlet.ResultActions refund(UUID attendanceId, String token, String body) throws Exception {
        return mvc.perform(post("/admin/attendances/{id}/refund", attendanceId).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(body));
    }

    @Test
    @DisplayName("devolver o pagamento pela rota do Painel: so o ADMIN, com motivo, so o que foi pago pelo Asaas, e uma vez")
    void refundThroughTheRoute() throws Exception {
        shop();
        var admin = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(admin.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        String reason = "{\"reason\":\"NOT_FINISHED\"}";
        Attendance paid = finishedAndReceived(PaymentMethod.PIX);

        refund(paid.getId(), admin.token(), reason).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFUND_NOT_VIA_GATEWAY"));
        String charge = "pay_" + UUID.randomUUID();
        paid.setAsaasPaymentId(charge);
        paid.setAsaasStatus("PENDING");
        paid = attendanceRepository.save(paid);
        refund(paid.getId(), admin.token(), reason).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHARGE_NOT_PAID"));
        paid.setAsaasStatus("RECEIVED");
        paid = attendanceRepository.save(paid);

        refund(paid.getId(), ownerToken, reason).andExpect(status().isForbidden());
        refund(paid.getId(), admin.token(), "{}").andExpect(status().isUnprocessableEntity());
        refund(UUID.randomUUID(), admin.token(), reason).andExpect(status().isNotFound());
        org.mockito.Mockito.verify(asaas, org.mockito.Mockito.never()).refund(charge);

        org.mockito.Mockito.doReturn("REFUNDED").when(asaas).refund(charge);
        refund(paid.getId(), admin.token(), reason).andExpect(status().isOk())
                .andExpect(jsonPath("$.attendance_id").value(paid.getId().toString()))
                .andExpect(jsonPath("$.reason").value("NOT_FINISHED"))
                .andExpect(jsonPath("$.asaas_status").value("REFUNDED"))
                .andExpect(jsonPath("$.refunded_at").exists());
        refund(paid.getId(), admin.token(), reason).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_REFUNDED"));
        org.mockito.Mockito.verify(asaas, org.mockito.Mockito.times(1)).refund(charge);
    }

    @Test
    @DisplayName("estorno-pelo-aviso-do-asaas: o aviso que chega antes da resposta espera o estorno terminar e nao apaga o motivo")
    void noticeBeforeTheAnswer() throws Exception {
        shop();
        Attendance paid = finishedAndReceived(PaymentMethod.PIX);
        String charge = "pay_" + UUID.randomUUID();
        paid.setAsaasPaymentId(charge);
        paid.setAsaasStatus("RECEIVED");
        attendanceRepository.save(paid);
        var asked = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            asked.countDown();
            Thread.sleep(700); // a resposta demora; o aviso chega neste meio-tempo
            return "REFUNDED";
        }).when(asaas).refund(charge);

        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var refund = pool.submit(() -> paymentService.refund(paid.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED));
            assertThat(asked.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            paymentService.onGatewayEvent(paid.getId(), charge, "REFUNDED", false);
            refund.get();
        } finally {
            pool.shutdownNow();
        }
        Attendance after = attendanceRepository.findById(paid.getId()).orElseThrow();
        assertThat(after.getRefundReason()).isEqualTo(com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED);
        assertThat(after.getPaymentStatus()).isEqualTo(com.ospaulos.vupth.domain.payment.PaymentStatus.REFUNDED);
    }

    @Test
    @DisplayName("abatimento-da-divida (DEC-343): reservado nao conta no saldo; pago pelo Asaas abate ate R$ 5; estornado, a divida volta")
    void abatementLifecycle() throws Exception {
        shop();
        UUID pro = UUID.fromString(professionalId);
        Attendance base = finishedAndReceived(PaymentMethod.PIX);
        // duas dividas reais do por fora, R$ 2,90 cada (R$ 5,80)
        for (int i = 0; i < 2; i++) {
            debtRepository.save(new com.ospaulos.vupth.domain.debt.model.ProfessionalDebt(pro, UUID.randomUUID(), new BigDecimal("2.90"),
                    com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE, false, OffsetDateTime.now()));
        }
        assertThat(debtService.abatementFor(base, new BigDecimal("30.00"))).isEqualByComparingTo("5.00");

        base.setAsaasPaymentId("pay_abat");
        base.setAsaasStatus("PENDING");
        debtService.reserveAbatement(base, new BigDecimal("5.00"));
        assertThat(debtRepository.sumOpen(pro, false)).as("reservado nao conta no saldo").isEqualByComparingTo("5.80");
        assertThat(debtService.abatementFor(base, new BigDecimal("30.00"))).as("o reservado nao se abate duas vezes")
                .isEqualByComparingTo("0.80");

        base.setAsaasStatus("RECEIVED");
        debtService.recordOnReceived(base, PaymentMethod.PIX);
        mvc.perform(get("/professional/me/debt").header("Authorization", ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.open_amount").value(0.80))
                .andExpect(jsonPath("$.items[?(@.origin=='ABATEMENT' && @.amount==-5.0 && @.status=='OPEN')]").isNotEmpty());

        // DEC-347/348: a aba traz so o pendente, com o atendimento; o historico do dia traz tudo, com os totais
        mvc.perform(get("/professional/me/debt").header("Authorization", ownerToken))
                .andExpect(jsonPath("$.items[?(@.origin=='ABATEMENT')].abated_at").isNotEmpty())
                .andExpect(jsonPath("$.items[?(@.origin=='ABATEMENT')].professional_share").value(30.0));
        String today = java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo")).toString();
        mvc.perform(get("/professional/me/debt/history").param("dateFrom", today).param("dateTo", today)
                        .header("Authorization", ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date_from").value(today))
                .andExpect(jsonPath("$.debt_amount").value(5.80))
                .andExpect(jsonPath("$.abated_amount").value(5.0))
                .andExpect(jsonPath("$.items.length()").value(3));

        debtService.cancelAbatement(base);
        assertThat(debtRepository.sumOpen(pro, false)).as("estornado, a divida volta").isEqualByComparingTo("5.80");
        assertThat(debtRepository.existsByAttendanceIdAndOrigin(base.getId(),
                com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE)).as("o abatimento nao e divida do corte").isFalse();
    }

    @Autowired com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository penaltyEvents;

    /** Um caso da conta por fora: multa, desconto e adicional do encaixe no atendimento; o que se espera na divida e no recebido. */
    private record Case(String name, String fine, String discount, String fitIn, boolean liveCharge, String body, String debt,
                        String received) {}

    /** Um corte de R$ 32,90 (o profissional recebe R$ 30,00) terminado e ainda sem pagamento. */
    private Attendance finishedUnpaid(Case c) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String body = "{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + establishmentId
                + "\",\"clientId\":\"" + client.id() + "\",\"serviceItemIds\":[\"" + service + "\"],\"scheduledTime\":\""
                + OffsetDateTime.now() + "\"}";
        String created = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", client.token()).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Attendance a = attendanceRepository.findById(UUID.fromString(mapper.readTree(created).get("id").asText())).orElseThrow();
        a.setStatus(AttendanceStatus.FINISHED);
        a.setEndTime(OffsetDateTime.now());
        if (c.discount() != null) {
            a.setDiscount(new BigDecimal(c.discount()));
        }
        if (c.fitIn() != null) {
            a.setFitInExtra(new BigDecimal(c.fitIn()));
        }
        if (c.liveCharge()) {
            a.setAsaasPaymentId("pay_" + a.getId());
            a.setAsaasStatus("PENDING");
            a.setAsaasSplitAmount(new BigDecimal("30.00"));
        }
        a = attendanceRepository.save(a);
        if (c.fine() != null) {
            var fine = new com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent(a.getClient(),
                    com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_ARRIVAL, null, 0, new BigDecimal(c.fine()));
            fine.setChargedAttendanceId(a.getId());
            penaltyEvents.save(fine);
        }
        return a;
    }

    private BigDecimal outsideDebtOf(Attendance a) {
        return debtRepository.findByAttendanceIdIn(java.util.List.of(a.getId())).stream()
                .filter(d -> d.getOrigin() == com.ospaulos.vupth.domain.debt.model.DebtOrigin.PAID_OUTSIDE)
                .map(com.ospaulos.vupth.domain.debt.model.ProfessionalDebt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    @DisplayName("divida-por-fora-com-multa (DEC-406/408): servico + taxas + multa por fora, com cupom, encaixe e cobranca do Asaas aberta")
    void outsideMatrix() throws Exception {
        shop();
        doReturn(true).when(features).isEnabled(eq("profissional_paga_taxa"), any());
        String cash = "{\"method\":\"DINHEIRO\"}";
        var cases = java.util.List.of(
                new Case("sem multa", null, null, null, false, cash, "2.90", null),
                new Case("o exemplo do Andre: multa de 5", "5.00", null, null, false, cash, "7.90", "37.90"),
                new Case("multa de 3 no cartao", "3.00", null, null, false, "{\"method\":\"CARTAO\"}", "5.90", "35.90"),
                new Case("duas multas somadas (5 + 3) na nota", "8.00", null, null, false, "{\"method\":\"NOTA\"}", "10.90", "40.90"),
                new Case("Pix direto ao profissional tambem e por fora", "5.00", null, null, false, "{\"method\":\"PIX\"}", "7.90", "37.90"),
                new Case("sem dizer a forma", "5.00", null, null, false, "{}", "7.90", "37.90"),
                new Case("cupom de 10, sem multa: nada a dever", null, "10.00", null, false, cash, "0", null),
                new Case("cupom de 10 com multa: so a multa", "5.00", "10.00", null, false, cash, "5.00", "27.90"),
                new Case("cupom de 1 com multa", "5.00", "1.00", null, false, cash, "6.90", "36.90"),
                new Case("borda: cupom igual a taxa (2,90)", null, "2.90", null, false, cash, "0", null),
                new Case("borda: cupom igual a taxa, com multa", "5.00", "2.90", null, false, cash, "5.00", "35.00"),
                new Case("borda: cupom do preco inteiro, com multa", "5.00", "32.90", null, false, cash, "5.00", "5.00"),
                new Case("encaixe de 15,01 com multa (2,90 + 7,51 + 5,00)", "5.00", null, "15.01", false, cash, "15.41", "52.91"),
                new Case("cobranca do Asaas aberta e pago em dinheiro", null, null, null, true, cash, "2.90", null),
                new Case("cobranca do Asaas aberta, dinheiro e multa", "5.00", null, null, true, cash, "7.90", "37.90"),
                new Case("valor digitado com a multa", "5.00", null, null, false, "{\"method\":\"DINHEIRO\",\"received_amount\":37.90}", "7.90", "37.90"),
                new Case("valor digitado sem a multa: vale o digitado", "5.00", null, null, false, "{\"method\":\"DINHEIRO\",\"received_amount\":32.90}", "2.90", "32.90"));
        BigDecimal total = BigDecimal.ZERO;
        try {
            for (Case c : cases) {
                Attendance a = finishedUnpaid(c);
                mvc.perform(post("/attendances/{id}/payment/confirm", a.getId()).contentType(MediaType.APPLICATION_JSON)
                                .content(c.body()).header("Authorization", ownerToken))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
                assertThat(outsideDebtOf(a)).as("divida — " + c.name()).isEqualByComparingTo(c.debt());
                BigDecimal received = attendanceRepository.findById(a.getId()).orElseThrow().getReceivedAmount();
                if (c.received() == null) {
                    assertThat(received).as("recebido — " + c.name()).isNull();
                } else {
                    assertThat(received).as("recebido — " + c.name()).isEqualByComparingTo(c.received());
                }
                total = total.add(new BigDecimal(c.debt()));
            }
            mvc.perform(get("/professional/me/debt").header("Authorization", ownerToken))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.open_amount").value(total.doubleValue()));

            // DEC-420/427: o Painel ve o mesmo total, separado: 61,00 de multas e o resto do app; sem o nome do cliente
            mvc.perform(get("/admin/debts/{id}", professionalId).header("Authorization", ownerToken)).andExpect(status().isForbidden());
            var admin = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
            BaseUser base = userRepository.findById(UUID.fromString(admin.id())).orElseThrow();
            base.addRole(RoleType.ADMIN);
            userRepository.save(base);
            String body = mvc.perform(get("/admin/debts/{id}", professionalId).header("Authorization", admin.token()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.real.total").value(total.doubleValue()))
                    .andExpect(jsonPath("$.real.penalty_amount").value(61.0))
                    .andExpect(jsonPath("$.real.app_amount").value(total.subtract(new BigDecimal("61.00")).doubleValue()))
                    .andExpect(jsonPath("$.real.abated_amount").value(0))
                    .andExpect(jsonPath("$.real.items[0].appointment_id").isNotEmpty())
                    .andExpect(jsonPath("$.real.items[0].service_names[0]").value("Corte"))
                    .andExpect(jsonPath("$.simulated.items").isEmpty())
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("client");
        } finally {
            org.mockito.Mockito.reset(features);
        }
    }

    @Test
    @DisplayName("DEC-406, o exemplo inteiro: por fora com multa deve 7,90; os proximos dois pelo Asaas abatem 5,00 e 2,90; zera")
    void exampleUntilZero() throws Exception {
        shop();
        UUID pro = UUID.fromString(professionalId);
        doReturn(true).when(features).isEnabled(eq("profissional_paga_taxa"), any());
        try {
            Attendance outside = finishedUnpaid(new Case("por fora", "5.00", null, null, false, null, null, null));
            paymentService.confirm(outside.getId(), pro, PaymentMethod.DINHEIRO);
            assertThat(debtRepository.sumOpen(pro, false)).isEqualByComparingTo("7.90");

            for (String[] step : new String[][]{{"5.00", "2.90"}, {"2.90", "0"}}) {
                Attendance viaApp = finishedUnpaid(new Case("pelo app", null, null, null, true, null, null, null));
                BigDecimal abated = debtService.abatementFor(viaApp, new BigDecimal("30.00"));
                assertThat(abated).isEqualByComparingTo(step[0]);
                debtService.reserveAbatement(viaApp, abated);
                assertThat(paymentService.onGatewayEvent(viaApp.getId(), viaApp.getAsaasPaymentId(), "RECEIVED", true)).isTrue();
                assertThat(outsideDebtOf(viaApp)).as("pago pelo Asaas nao gera divida").isEqualByComparingTo("0");
                assertThat(debtRepository.sumOpen(pro, false)).isEqualByComparingTo(step[1]);
            }
        } finally {
            org.mockito.Mockito.reset(features);
        }
    }

    @Test
    @DisplayName("cobranca aberta com abatimento reservado e paga em dinheiro: a reserva nao vale, a divida soma, sem erro")
    void reservedAbatementPaidOutside() throws Exception {
        shop();
        UUID pro = UUID.fromString(professionalId);
        doReturn(true).when(features).isEnabled(eq("profissional_paga_taxa"), any());
        try {
            Attendance first = finishedUnpaid(new Case("por fora", "5.00", null, null, false, null, null, null));
            paymentService.confirm(first.getId(), pro, PaymentMethod.DINHEIRO);
            Attendance second = finishedUnpaid(new Case("cobranca aberta", null, null, null, true, null, null, null));
            debtService.reserveAbatement(second, debtService.abatementFor(second, new BigDecimal("30.00")));
            mvc.perform(post("/attendances/{id}/payment/confirm", second.getId()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"method\":\"DINHEIRO\"}").header("Authorization", ownerToken))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
            assertThat(outsideDebtOf(second)).isEqualByComparingTo("2.90");
            assertThat(debtRepository.sumOpen(pro, false)).isEqualByComparingTo("10.80");
            assertThat(debtRepository.findByAttendanceIdIn(java.util.List.of(second.getId()))).hasSize(1);
        } finally {
            org.mockito.Mockito.reset(features);
        }
    }

    @Test
    @DisplayName("Asaas desligado (DEC-186): com multa por fora nao ha divida e o recebido fica o de sempre")
    void keyOffNoDebtWithPenalty() throws Exception {
        shop();
        Attendance a = finishedUnpaid(new Case("chave desligada", "5.00", null, null, false, null, null, null));
        paymentService.confirm(a.getId(), UUID.fromString(professionalId), PaymentMethod.DINHEIRO);
        assertThat(outsideDebtOf(a)).isEqualByComparingTo("0");
        assertThat(attendanceRepository.findById(a.getId()).orElseThrow().getReceivedAmount()).isNull();
    }
}
