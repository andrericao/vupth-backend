package com.ospaulos.vupth.integrations.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DEC-273 (cpf-prazo-e-trava): com a trava valendo (Asaas REAL e o prazo vencido), a loja do dono sem CPF some da lista e da busca,
 * o link direto mostra available=false, entrar devolve 409 ESTABLISHMENT_UNAVAILABLE e o Partner le o motivo. O profissional sem
 * CPF some para o cliente e recusa entrada (409 PROFESSIONAL_UNAVAILABLE). Fora da trava, nada muda. DEC-327: o prazo e de cada
 * pessoa, a leitura dos termos + 7 dias; quem nao leu fica sem prazo e sem trava.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CpfLockIntegrationTest {

    private static final String CPF = "52998224725";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TransactionTemplate tx;
    @Autowired UserRepository users;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @MockBean PaymentGatewayService gateway;

    private final Faker faker = new Faker();

    @BeforeEach
    void lockOn() {
        when(gateway.cpfRequired()).thenReturn(true);
        when(gateway.notice()).thenReturn(Optional.empty());
        when(gateway.cpfLockStartsAt()).thenReturn(java.time.OffsetDateTime.parse("2026-12-07T03:00:00Z"));
    }

    /** DEC-327: a pessoa leu a versao exigida ha {@code days} dias (o cadastro grava a leitura de agora). */
    private void readDaysAgo(String userId, int days) {
        jdbc.update("UPDATE user_terms_reading SET read_at = now() - make_interval(days => ?) WHERE user_id = ?",
                days, UUID.fromString(userId));
    }

    private void setCpf(String userId, String cpf) {
        tx.executeWithoutResult(s -> users.findById(UUID.fromString(userId)).orElseThrow().setCpf(cpf));
    }

    private record Store(TestUserUtils.UserAuthAndToken owner, TestUserUtils.EstablishmentData estab, String itemId) {}

    private Store store(String ownerCpf) throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var estab = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token());
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), estab.id(), "Prof Dono");
        TestUserUtils.releaseAgenda(tx, professionalRepository, estab.id());
        var item = TestUserUtils.createServiceItem(mvc, mapper, estab.id(), owner.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30));
        setCpf(owner.id(), ownerCpf);
        readDaysAgo(owner.id(), 9);
        return new Store(owner, estab, item.id());
    }

    private ResultActions cutRequest(String clientToken, String professionalId, Store s) throws Exception {
        return mvc.perform(post("/attendances/cut-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", clientToken)
                .content("{\"professionalId\":\"" + professionalId + "\",\"establishmentId\":\"" + s.estab().id()
                        + "\",\"serviceItemIds\":[\"" + s.itemId() + "\"]}"));
    }

    @Test
    @DisplayName("dono sem CPF: some da lista e da busca; link direto available=false; entrar da 409; o Partner ve CPF_PENDING")
    void ownerWithoutCpf_storeLocked() throws Exception {
        Store s = store(null);

        assertThat(mvc.perform(get("/establishment")).andReturn().getResponse().getContentAsString())
                .doesNotContain(s.estab().id());
        assertThat(mvc.perform(get("/establishment").param("name", s.estab().name())).andReturn().getResponse()
                .getContentAsString()).doesNotContain(s.estab().id());

        mvc.perform(get("/establishment/id/" + s.estab().id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.hidden_reason").value("CPF_PENDING"));

        mvc.perform(get("/establishment/mine").header("Authorization", s.owner().token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hidden_reason").value("CPF_PENDING"));

        mvc.perform(get("/payment-gateway").header("Authorization", s.owner().token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cpf_required").value(true))
                .andExpect(jsonPath("$.cpf_pending").value(true))
                .andExpect(jsonPath("$.cpf_deadline").exists());

        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        cutRequest(client.token(), s.owner().id(), s)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ESTABLISHMENT_UNAVAILABLE"));

        mvc.perform(patch("/establishment/" + s.estab().id() + "/open-status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", s.owner().token())
                        .content("{\"openStatus\":\"OPEN\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACCOUNT_INCOMPLETE"));

        // cliente: nao recebe dinheiro, nunca fica pendente
        mvc.perform(get("/payment-gateway").header("Authorization", client.token()))
                .andExpect(jsonPath("$.cpf_pending").value(false));
    }

    @Test
    @DisplayName("dono com CPF: a loja aparece (available=true, sem motivo) e o Partner nao ve pendencia")
    void ownerWithCpf_storeVisible() throws Exception {
        Store s = store(CPF);

        assertThat(mvc.perform(get("/establishment").param("name", s.estab().name())).andReturn().getResponse()
                .getContentAsString()).contains(s.estab().id());
        mvc.perform(get("/establishment/id/" + s.estab().id()))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.hidden_reason").doesNotExist());
        mvc.perform(get("/payment-gateway").header("Authorization", s.owner().token()))
                .andExpect(jsonPath("$.cpf_pending").value(false));
    }

    @Test
    @DisplayName("profissional sem CPF numa loja com CPF: some para o cliente (o dono ve todos) e entrar com ele da 409")
    void professionalWithoutCpf_hiddenForClients() throws Exception {
        Store s = store(CPF);
        var pro = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro.token(), s.estab().id(), "Prof Sem CPF");
        readDaysAgo(pro.id(), 9);
        // a lista da loja so mostra profissional com servico (nome unico na loja: o dono ja tem "Corte")
        TestUserUtils.createServiceItem(mvc, mapper, s.estab().id(), pro.token(),
                ServiceItemType.CORTE_MAQUINA, "Corte do segundo", BigDecimal.valueOf(30));

        String publicView = mvc.perform(get("/establishment/id/" + s.estab().id() + "/professionals-with-queue"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(publicView).doesNotContain(pro.id()).contains(s.owner().id());

        String ownerView = mvc.perform(get("/establishment/id/" + s.estab().id() + "/professionals-with-queue")
                        .header("Authorization", s.owner().token()))
                .andReturn().getResponse().getContentAsString();
        assertThat(ownerView).contains(pro.id());

        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        cutRequest(client.token(), pro.id(), s)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFESSIONAL_UNAVAILABLE"));
    }

    @Test
    @DisplayName("sem CPF com o prazo vencido, ir para Trabalhando da 422 ACCOUNT_INCOMPLETE; com o CPF, o codigo some")
    void withoutCpf_cannotStartWorking() throws Exception {
        Store s = store(null);
        startWorking(s).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACCOUNT_INCOMPLETE"));

        setCpf(s.owner().id(), CPF);
        assertThat(startWorking(s).andReturn().getResponse().getContentAsString()).doesNotContain("ACCOUNT_INCOMPLETE");
    }

    private ResultActions startWorking(Store s) throws Exception {
        return mvc.perform(patch("/professional/me/status")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", s.owner().token())
                .content("{\"status\":\"WORKING\"}"));
    }

    @Test
    @DisplayName("DEC-327: leu ha 2 dias (prazo correndo): dono sem CPF segue na lista; pendente, com o prazo dele")
    void withinOwnDeadline_nothingChanges() throws Exception {
        Store s = store(null);
        readDaysAgo(s.owner().id(), 2);
        String expected = com.ospaulos.vupth.domain.payment.service.CpfLock.deadlineFrom(java.time.OffsetDateTime.now().minusDays(2))
                .withOffsetSameInstant(java.time.ZoneOffset.UTC).toString().substring(0, 16);

        assertThat(mvc.perform(get("/establishment").param("name", s.estab().name())).andReturn().getResponse()
                .getContentAsString()).contains(s.estab().id());
        mvc.perform(get("/establishment/id/" + s.estab().id()))
                .andExpect(jsonPath("$.available").value(true));
        mvc.perform(get("/payment-gateway").header("Authorization", s.owner().token()))
                .andExpect(jsonPath("$.cpf_required").value(false))
                .andExpect(jsonPath("$.cpf_pending").value(true))
                .andExpect(jsonPath("$.cpf_deadline").value(org.hamcrest.Matchers.startsWith(expected)));
    }

    @Test
    @DisplayName("DEC-327: quem nao leu os termos fica sem prazo e sem trava, mesmo sem CPF")
    void unread_noDeadlineNoLock() throws Exception {
        Store s = store(null);
        jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", UUID.fromString(s.owner().id()));

        assertThat(mvc.perform(get("/establishment").param("name", s.estab().name())).andReturn().getResponse()
                .getContentAsString()).contains(s.estab().id());
        mvc.perform(get("/payment-gateway").header("Authorization", s.owner().token()))
                .andExpect(jsonPath("$.cpf_required").value(false))
                .andExpect(jsonPath("$.cpf_pending").value(false))
                .andExpect(jsonPath("$.cpf_deadline").doesNotExist());
    }

    @Test
    @DisplayName("cpf-sem-asaas-ligado: Asaas desligado ou sandbox (sem prazo): dono sem CPF nao fica pendente, sem prazo e sem trava")
    void asaasOff_noCpfSignal() throws Exception {
        when(gateway.cpfLockStartsAt()).thenReturn(null);
        Store s = store(null);

        mvc.perform(get("/payment-gateway").header("Authorization", s.owner().token()))
                .andExpect(jsonPath("$.cpf_required").value(false))
                .andExpect(jsonPath("$.cpf_pending").value(false))
                .andExpect(jsonPath("$.cpf_deadline").doesNotExist());
        mvc.perform(get("/establishment/id/" + s.estab().id()))
                .andExpect(jsonPath("$.available").value(true));
    }
}
