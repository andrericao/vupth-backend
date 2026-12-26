package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.address.model.Address;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.payment.repository.PaymentAccountRepository;
import com.ospaulos.vupth.domain.payment.service.PaymentAccountService;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * soltar-travas-do-asaas-real-na-dev (BAK-21, DEC-332): ASAAS_REAL_TEST solta o Asaas REAL para o teste acompanhado, so no
 * staging. A subconta usa os dados do cadastro (falta algum: 422 com a lista); a cobranca real usa o CPF do cliente.
 */
class AsaasRealTestTest {

    private static final String REAL = "https://api.asaas.com/v3";
    private static final String CPF = "52998224725";

    /** {@code staging}: o repositorio diz que aqui pode (a linha do application-staging.properties). */
    private static AsaasProperties real(boolean realTest, boolean staging) {
        return new AsaasProperties("k", REAL, "", realTest, staging);
    }

    @Test
    @DisplayName("a variavel so solta o real no staging; fora dele (producao incluida) ela e ignorada; sem ela, o real segue travado")
    void onlyInStaging() {
        assertThat(real(true, true).clientEnabled()).isTrue();
        assertThat(real(true, true).realTest()).isTrue();
        assertThat(real(true, false).clientEnabled()).as("fora do staging").isFalse();
        assertThat(real(true, false).realTest()).isFalse();
        assertThat(real(false, true).clientEnabled()).as("sem a variavel").isFalse();
        assertThat(new AsaasProperties("k", "https://api-sandbox.asaas.com/v3", "").clientEnabled()).as("sandbox de sempre").isTrue();
    }

    @Test
    @DisplayName("so o application-staging.properties traz a liberacao; o prod e o padrao nao")
    void onlyStagingFileAllows() throws Exception {
        java.util.Properties staging = new java.util.Properties();
        java.util.Properties prod = new java.util.Properties();
        java.util.Properties base = new java.util.Properties();
        staging.load(getClass().getResourceAsStream("/config/application-staging.properties"));
        prod.load(getClass().getResourceAsStream("/config/application-prod.properties"));
        base.load(getClass().getResourceAsStream("/config/application.properties"));
        assertThat(staging.getProperty("vupth.asaas.real-test-allowed")).isEqualTo("true");
        assertThat(prod.getProperty("vupth.asaas.real-test-allowed")).isNull();
        assertThat(base.getProperty("vupth.asaas.real-test-allowed")).isNull();
    }

    private static BaseUser fullUser() {
        BaseUser u = new BaseUser();
        u.setId(UUID.randomUUID());
        u.setFirstName("Beto");
        u.setLastName("Real");
        u.setEmail("beto@exemplo.com");
        u.setCpf("529.982.247-25");
        u.setBirthDate(LocalDate.of(1990, 5, 1));
        u.setPhone("(11) 98888-7777");
        Address a = new Address();
        a.setStreet("Rua A");
        a.setNumber("10");
        a.setNeighborhood("Centro");
        a.setZipCode("01310100");
        u.addAddress(a);
        u.getAddress().get(0).setIsMain(true);
        return u;
    }

    @Test
    @DisplayName("subconta real: os dados do cadastro, so digitos no CPF, telefone e CEP; com a renda da variavel")
    void realSubaccountFromProfile() {
        PaymentAccountRepository accounts = mock(PaymentAccountRepository.class);
        UserRepository users = mock(UserRepository.class);
        AsaasClient client = mock(AsaasClient.class);
        BaseUser u = fullUser();
        when(users.findById(u.getId())).thenReturn(Optional.of(u));
        when(accounts.findById(u.getId())).thenReturn(Optional.empty());
        when(accounts.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(client.createSubaccount(any())).thenReturn(new AsaasClient.Subaccount("acc_r", "wallet_r"));
        PaymentAccountService service = new PaymentAccountService(accounts, users, client, real(true, true));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "realTestIncome", 4000);

        var state = service.open(u.getId(), "v1", "ip");

        assertThat(state.mode()).isEqualTo("REAL");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(client).createSubaccount(body.capture());
        assertThat(body.getValue()).containsEntry("name", "Beto Real").containsEntry("email", "beto@exemplo.com")
                .containsEntry("cpfCnpj", CPF).containsEntry("birthDate", "1990-05-01").containsEntry("mobilePhone", "11988887777")
                .containsEntry("incomeValue", 4000).containsEntry("address", "Rua A").containsEntry("addressNumber", "10")
                .containsEntry("province", "Centro").containsEntry("postalCode", "01310100");
    }

    @Test
    @DisplayName("subconta real sem algum dado: 422 PAYMENT_ACCOUNT_REAL_DATA_MISSING com o que falta; sem a variavel, 409 como antes")
    void realSubaccountMissingData() {
        BaseUser u = new BaseUser();
        u.setId(UUID.randomUUID());
        u.setFirstName("Beto");
        assertThatThrownBy(() -> PaymentAccountServiceAccess.realBody(u, 0))
                .isInstanceOfSatisfying(AsaasException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("PAYMENT_ACCOUNT_REAL_DATA_MISSING");
                    assertThat(e.getMessage()).contains("CPF", "data de nascimento", "telefone", "endereço principal", "renda");
                });

        PaymentAccountRepository accounts = mock(PaymentAccountRepository.class);
        UserRepository users = mock(UserRepository.class);
        AsaasClient client = mock(AsaasClient.class);
        when(accounts.findById(u.getId())).thenReturn(Optional.empty());
        PaymentAccountService locked = new PaymentAccountService(accounts, users, client, real(false, true));
        assertThatThrownBy(() -> locked.open(u.getId(), "v1", "ip"))
                .isInstanceOfSatisfying(AsaasException.class, e -> assertThat(e.getCode()).isEqualTo("PAYMENT_ACCOUNT_REAL_NOT_READY"));
        verify(client, never()).createSubaccount(any());
    }

    private static Attendance attendance(String clientCpf) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        BaseUser user = new BaseUser();
        user.setId(UUID.randomUUID());
        user.setEmail("ana@exemplo.com");
        user.setFirstName("Ana");
        user.setCpf(clientCpf);
        a.setClient(new Client(user));
        BaseUser pro = new BaseUser();
        pro.setId(UUID.randomUUID());
        a.setProfessional(new com.ospaulos.vupth.domain.professional.model.Professional(pro));
        return a;
    }

    @Test
    @DisplayName("cobranca real no teste: sai com o CPF do cliente (so digitos); sem CPF, ou sem a variavel, nada e criado")
    void realChargeUsesClientCpf() {
        AsaasClient client = mock(AsaasClient.class);
        AppSettingService settings = mock(AppSettingService.class);
        when(settings.flag(AppSettingService.ASAAS_CONNECTED, false)).thenReturn(true);
        when(client.ensureCustomer(any(AsaasClient.Party.class), anyString())).thenReturn(new AsaasClient.Customer("cus_r", true));
        when(client.createCharge(eq("cus_r"), any(), eq("PIX"), anyString(), anyString(), any()))
                .thenReturn(new AsaasClient.Charge("pay_r", "PENDING", new BigDecimal("5.00"), "PIX", "https://asaas/i/r", "ref"));
        when(client.pixQrCode("pay_r")).thenReturn(new AsaasClient.PixQr("000201PIX", "img"));
        var accountsService = mock(PaymentAccountService.class);
        when(accountsService.walletFor(any(), eq("REAL"))).thenReturn(Optional.of("wallet_r")); // DEC-413: so com a conta ativa

        // o REAL so vale depois dos 7 dias do aviso: o dia da conexao fica la atras
        when(settings.text(PaymentGatewayService.CONNECTED_AT)).thenReturn(java.time.OffsetDateTime.now().minusDays(10).toString());

        Attendance withCpf = attendance("529.982.247-25");
        new PaymentGatewayService(real(true, true), client, settings, accountsService).ensureCharge(withCpf, new BigDecimal("5.00"));
        assertThat(withCpf.getAsaasPaymentId()).isEqualTo("pay_r");
        assertThat(withCpf.getAsaasMode()).isEqualTo("REAL");
        verify(client).ensureCustomer(any(AsaasClient.Party.class), eq(CPF));

        Attendance noCpf = attendance(null);
        new PaymentGatewayService(real(true, true), client, settings, accountsService).ensureCharge(noCpf, new BigDecimal("5.00"));
        assertThat(noCpf.getAsaasPaymentId()).isNull();

        Attendance locked = attendance(CPF);
        new PaymentGatewayService(real(false, true), client, settings, accountsService).ensureCharge(locked, new BigDecimal("5.00"));
        assertThat(locked.getAsaasPaymentId()).isNull();
    }

    /** Acesso ao corpo da subconta real (pacote do servico). */
    static final class PaymentAccountServiceAccess {
        static Map<String, Object> realBody(BaseUser u, int income) {
            try {
                var m = PaymentAccountService.class.getDeclaredMethod("realSubaccountBody", BaseUser.class, int.class);
                m.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<String, Object> body = (Map<String, Object>) m.invoke(null, u, income);
                return body;
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw (RuntimeException) e.getCause();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
