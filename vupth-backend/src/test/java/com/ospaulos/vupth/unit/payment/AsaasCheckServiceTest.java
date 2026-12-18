package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.payment.PaymentStatus;
import com.ospaulos.vupth.domain.payment.service.AsaasCheckService;
import com.ospaulos.vupth.domain.payment.service.AsaasCheckService.Issue;
import com.ospaulos.vupth.domain.payment.service.AsaasCheckService.Report;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.shared.PeriodTooLongException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** conferencia-do-asaas (DEC-407/408): o Asaas (servidor falso do JDK) contra o que o app gravou. So leitura. */
class AsaasCheckServiceTest {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 7);
    private static final LocalDate TO = LocalDate.of(2026, 12, 13);

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final ClientPenaltyEventRepository penalties = mock(ClientPenaltyEventRepository.class);
    private final ProfessionalDebtRepository debts = mock(ProfessionalDebtRepository.class);
    private final PaymentGatewayService gateway = mock(PaymentGatewayService.class);

    private final List<String> payments = new ArrayList<>();
    private final List<String> movements = new ArrayList<>();
    private final Map<String, String> single = new ConcurrentHashMap<>();
    private final List<String> calls = new ArrayList<>();
    private boolean endless;

    private HttpServer server;
    private AsaasCheckService service;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/sandbox/v3", exchange -> {
            String path = exchange.getRequestURI().getPath().substring("/sandbox/v3".length());
            calls.add(exchange.getRequestMethod() + " " + path + "?" + exchange.getRequestURI().getQuery());
            String body = switch (path) {
                case "/payments" -> list(payments);
                case "/financialTransactions" -> list(movements);
                case "/finance/balance" -> "{\"balance\":100.5}";
                default -> single.get(path.substring("/payments/".length()));
            };
            byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        service = service("k");
        when(gateway.mode()).thenReturn("SANDBOX");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AsaasCheckService service(String key) {
        AsaasClient client = new AsaasClient(new AsaasProperties(key,
                "http://localhost:" + server.getAddress().getPort() + "/sandbox/v3", ""), RestClient.create());
        return new AsaasCheckService(client, gateway, attendances, penalties, debts);
    }

    private String list(List<String> items) {
        return "{\"hasMore\":" + endless + ",\"data\":[" + String.join(",", items) + "]}";
    }

    private static String charge(String id, Object reference, String status, String value, String net, String split) {
        return "{\"id\":\"" + id + "\",\"externalReference\":\"" + reference + "\",\"status\":\"" + status + "\",\"value\":" + value
                + ",\"netValue\":" + net + ",\"split\":" + split + "}";
    }

    private static String split(String total, String status) {
        return "[{\"walletId\":\"w\",\"fixedValue\":" + total + ",\"totalValue\":" + total + ",\"status\":\"" + status + "\"}]";
    }

    private void moved(String type, String value, String link) {
        movements.add("{\"type\":\"" + type + "\",\"value\":" + value + ",\"" + link + "\":\"x\"}");
    }

    private Attendance attendance(String paymentId, String due, String split) {
        Attendance a = mock(Attendance.class);
        when(a.getId()).thenReturn(UUID.randomUUID());
        when(a.getAsaasPaymentId()).thenReturn(paymentId);
        when(a.getAmountDue()).thenReturn(new BigDecimal(due));
        when(a.getAsaasSplitAmount()).thenReturn(split == null ? null : new BigDecimal(split));
        when(a.getEffectivePaymentStatus()).thenReturn(PaymentStatus.PAID);
        return a;
    }

    private void known(Attendance... found) {
        when(attendances.findAllById(any())).thenReturn(List.of(found));
    }

    private List<Issue> onlyIssues(Report report) {
        assertThat(report.differences()).hasSize(1);
        return report.differences().get(0).issues();
    }

    @Test
    @DisplayName("tudo bate: multa na cobranca, abatimento no split, tarifa e extrato; o saque aparece a parte; so GET no Asaas")
    void everythingMatches() {
        Attendance a = attendance("pay_1", "32.90", "30.00");
        UUID id = a.getId();
        known(a);
        ClientPenaltyEvent fine = mock(ClientPenaltyEvent.class);
        when(fine.getChargedAttendanceId()).thenReturn(id);
        when(fine.getAmount()).thenReturn(new BigDecimal("5.00"));
        when(penalties.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(fine, mock(ClientPenaltyEvent.class)));
        when(debts.findByAttendanceIdIn(any())).thenReturn(List.of(
                new ProfessionalDebt(UUID.randomUUID(), id, new BigDecimal("-5.00"), DebtOrigin.ABATEMENT, false, OffsetDateTime.now())));
        payments.add(charge("pay_1", id, "RECEIVED", "37.90", "35.91", split("25.00", "DONE")));
        moved("PAYMENT_RECEIVED", "37.90", "paymentId");
        moved("PAYMENT_FEE", "-1.99", "paymentId");
        moved("INTERNAL_TRANSFER_DEBIT", "-25.00", "splitId");
        moved("TRANSFER", "-10.00", "transferId");

        Report r = service.check(FROM, TO);

        assertThat(r.matches()).isTrue();
        assertThat(r.differences()).isEmpty();
        assertThat(r.chargesChecked()).isEqualTo(1);
        assertThat(r.chargedTotal()).isEqualByComparingTo("37.90");
        assertThat(r.asaasFeeTotal()).isEqualByComparingTo("1.99");
        assertThat(r.toProfessionalsTotal()).isEqualByComparingTo("25.00");
        assertThat(r.account().expectedFromCharges()).isEqualByComparingTo("10.91");
        assertThat(r.account().statementFromCharges()).isEqualByComparingTo("10.91");
        assertThat(r.account().difference()).isEqualByComparingTo("0");
        assertThat(r.account().balanceNow()).isEqualByComparingTo("100.50");
        assertThat(r.account().otherMovements()).containsOnlyKeys("TRANSFER");
        assertThat(calls).allMatch(c -> c.startsWith("GET "))
                .anyMatch(c -> c.contains("paymentDate[ge]=2026-12-07&paymentDate[le]=2026-12-13"));
    }

    @Test
    @DisplayName("valor e split diferentes; o extrato mostra a diferenca em dinheiro")
    void valueAndSplitDiffer() {
        Attendance a = attendance("pay_1", "32.90", "30.00");
        known(a);
        payments.add(charge("pay_1", a.getId(), "RECEIVED", "33.90", "31.91", split("29.00", "DONE")));
        moved("PAYMENT_RECEIVED", "2.91", "paymentId");

        Report r = service.check(FROM, TO);

        assertThat(r.matches()).isFalse();
        assertThat(onlyIssues(r)).containsExactly(Issue.VALUE_DIFFERS, Issue.SPLIT_DIFFERS);
        assertThat(r.account().difference()).isEqualByComparingTo("2.00");
    }

    @Test
    @DisplayName("sem split: a parte do profissional ficou no app; abatida inteira, esta certo")
    void noSplit() {
        Attendance legacy = attendance("pay_1", "32.90", null);
        Attendance abated = attendance("pay_2", "7.90", "5.00");
        UUID abatedId = abated.getId();
        known(legacy, abated);
        when(debts.findByAttendanceIdIn(any())).thenReturn(List.of(new ProfessionalDebt(UUID.randomUUID(), abatedId,
                new BigDecimal("-5.00"), DebtOrigin.ABATEMENT, false, OffsetDateTime.now())));
        payments.add(charge("pay_1", legacy.getId(), "RECEIVED", "32.90", "30.91", "null"));
        payments.add(charge("pay_2", abatedId, "CONFIRMED", "7.90", "5.91", "[]"));

        Report r = service.check(FROM, TO);

        assertThat(onlyIssues(r)).containsExactly(Issue.NO_SPLIT);
        assertThat(r.differences().get(0).paymentId()).isEqualTo("pay_1");
    }

    @Test
    @DisplayName("split cancelado pelo Asaas depois de pago")
    void splitLost() {
        Attendance a = attendance("pay_1", "32.90", "30.00");
        known(a);
        payments.add(charge("pay_1", a.getId(), "RECEIVED", "32.90", "30.91", split("30.00", "CANCELLED")));

        Report r = service.check(FROM, TO);

        assertThat(onlyIssues(r)).containsExactly(Issue.SPLIT_LOST);
        assertThat(r.toProfessionalsTotal()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("pago so no Asaas; pago duas vezes (Recebi a mao); cobranca de ninguem; a estornada nao entra")
    void paidStates() {
        Attendance open = attendance("pay_1", "32.90", "30.00");
        when(open.getEffectivePaymentStatus()).thenReturn(PaymentStatus.PENDING);
        Attendance twice = attendance("pay_2", "32.90", "30.00");
        when(twice.getPaymentMarkedBy()).thenReturn(UUID.randomUUID());
        known(open, twice);
        payments.add(charge("pay_1", open.getId(), "RECEIVED", "32.90", "30.91", split("30.00", "DONE")));
        payments.add(charge("pay_2", twice.getId(), "RECEIVED", "32.90", "30.91", split("30.00", "DONE")));
        payments.add(charge("pay_3", "teste-do-admin", "RECEIVED", "10.00", "8.01", "null"));
        payments.add("{\"id\":\"pay_4\",\"status\":\"RECEIVED\",\"value\":10,\"netValue\":8.01}");
        payments.add(charge("pay_5", UUID.randomUUID(), "REFUNDED", "32.90", "30.91", "null"));

        Report r = service.check(FROM, TO);

        assertThat(r.chargesChecked()).isEqualTo(4);
        assertThat(r.differences()).extracting(row -> row.issues().get(0)).containsExactly(
                Issue.PAID_ONLY_IN_ASAAS, Issue.PAID_TWICE, Issue.UNKNOWN_CHARGE, Issue.UNKNOWN_CHARGE);
    }

    @Test
    @DisplayName("pago so no app: pergunta ao Asaas pelo id — paga em outro dia esta certo; em aberto ou desconhecida e diferenca")
    void paidOnlyInApp() {
        Attendance otherDay = attendance("pay_1", "32.90", "30.00");
        Attendance pending = attendance("pay_2", "32.90", "30.00");
        Attendance missing = attendance("pay_3", "32.90", "30.00");
        when(attendances.findPaidByAsaas(any(), any(), any())).thenReturn(List.of(otherDay, pending, missing));
        single.put("pay_1", charge("pay_1", otherDay.getId(), "RECEIVED", "32.90", "30.91", split("30.00", "DONE")));
        single.put("pay_2", charge("pay_2", pending.getId(), "PENDING", "32.90", "30.91", split("30.00", "PENDING")));

        Report r = service.check(FROM, TO);

        assertThat(r.chargesChecked()).isEqualTo(3);
        assertThat(r.chargedTotal()).isEqualByComparingTo("0");
        assertThat(r.differences()).hasSize(2).allSatisfy(
                row -> assertThat(row.issues()).containsExactly(Issue.PAID_ONLY_IN_APP));
    }

    @Test
    @DisplayName("lista maior que o teto: para em 10 paginas e nunca diz que bate")
    void truncated() {
        endless = true;

        Report r = service.check(FROM, TO);

        assertThat(r.truncated()).isTrue();
        assertThat(r.matches()).isFalse();
        assertThat(calls).filteredOn(c -> c.startsWith("GET /payments?")).hasSize(10);
    }

    @Test
    @DisplayName("periodo: sem datas, 7 dias; ate 31 dias; comeco depois do fim e erro; sem chave, 503")
    void period() {
        Report week = service.check(null, null);
        assertThat(week.from()).isEqualTo(week.to().minusDays(6));
        assertThat(service.check(FROM, FROM.plusDays(30)).matches()).isTrue();
        assertThatThrownBy(() -> service.check(FROM, FROM.plusDays(31))).isInstanceOf(PeriodTooLongException.class);
        assertThatThrownBy(() -> service.check(TO, FROM)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service("").check(FROM, TO)).isInstanceOfSatisfying(AsaasException.class,
                e -> assertThat(e.getCode()).isEqualTo("ASAAS_NOT_CONFIGURED"));
    }

    @Test
    @DisplayName("Asaas fora do ar ou com resposta estranha: erro, nunca um \"bate\" falso")
    void asaasBroken() {
        payments.add("{\"id\":");
        assertThatThrownBy(() -> service.check(FROM, TO)).isInstanceOf(AsaasException.class);
        server.stop(0);
        assertThatThrownBy(() -> service.check(FROM, TO)).isInstanceOf(AsaasException.class);
    }
}
