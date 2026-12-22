package com.ospaulos.vupth.domain.pricepolicy.service;

import com.ospaulos.vupth.domain.payment.PaymentAccountActivatedEvent;
import com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException;
import com.ospaulos.vupth.domain.pricepolicy.model.PriceChangeNotice;
import com.ospaulos.vupth.domain.pricepolicy.repository.PriceChangeNoticeRepository;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("aviso-de-preco-7-dias (DEC-414): avisa so quem muda, guarda o preco novo e o poe em vigor na data X")
class PricePolicyServiceTest {

    private final ServiceItemRepository items = mock(ServiceItemRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PushNotificationPublisher push = mock(PushNotificationPublisher.class);
    private final EmailSender mail = mock(EmailSender.class);
    private final PriceChangeNoticeRepository notices = mock(PriceChangeNoticeRepository.class);
    private final OffsetDateTime now = OffsetDateTime.parse("2026-12-18T15:00:00Z");
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-18T15:00:00Z"), ZoneOffset.UTC);
    private final UUID pro = UUID.randomUUID();
    private PricePolicyService service;

    @BeforeEach
    void setUp() {
        service = new PricePolicyService(items, jdbc, push, mail, notices, new AsaasProperties("k", "https://api-sandbox.asaas.com/v3", ""), clock);
        when(jdbc.queryForObject(eq("SELECT coalesce(max(version), 0) FROM price_policy"), eq(Integer.class))).thenReturn(2);
        when(jdbc.queryForList(contains("payment_account"), eq("SANDBOX")))
                .thenReturn(List.of(Map.of("id", pro, "email", "pro@exemplo.com")));
    }

    private ServiceItem legacy(String price) {
        ServiceItem item = new ServiceItem();
        item.setId(UUID.randomUUID());
        item.setCustomName("Corte");
        item.setPrice(new BigDecimal(price));
        return item;
    }

    private ServiceItem current(String proReceives) {
        ServiceItem item = new ServiceItem();
        item.setId(UUID.randomUUID());
        item.setCustomName("Barba");
        BigDecimal receives = new BigDecimal(proReceives);
        item.reprice(PriceSplit.clientPriceFor(receives), receives, receives);
        return item;
    }

    private void services(ServiceItem... list) {
        when(items.findByProfessionalId(pro)).thenReturn(List.of(list));
        for (ServiceItem i : list) {
            when(items.findById(i.getId())).thenReturn(Optional.of(i));
        }
    }

    private PriceChangeNotice notice(ServiceItem item, String newPrice) {
        return new PriceChangeNotice(item.getId(), pro, null, item.getPrice(), new BigDecimal(newPrice), item.getPrice(),
                now.minusDays(1), now.plusDays(6));
    }

    @Test
    @DisplayName("DEC-415: servico antigo de 30,00 passa a 32,90 para o cliente e ele segue recebendo 30,00; o da regra de agora nao muda")
    void plans() {
        PricePolicyService.Plan plan = service.plan(legacy("30.00"));
        assertThat(plan.legacy()).isTrue();
        assertThat(plan.proReceives()).isEqualByComparingTo("30.00");
        assertThat(plan.newPrice()).isEqualByComparingTo("32.90");

        assertThat(service.plan(current("40.00"))).isNull();
        ServiceItem stale = current("40.00");
        stale.setPrice(new BigDecimal("41.90"));
        assertThat(service.plan(stale).proReceives()).isEqualByComparingTo("40.00");
        assertThat(service.plan(legacy("0.00"))).isNull();
    }

    @Test
    @DisplayName("publicar: nenhum preco muda na hora; grava um aviso para 7 dias, so do servico que muda, e avisa uma vez")
    void publishOpensNotices() {
        ServiceItem old = legacy("30.00");
        ServiceItem fine = current("40.00");
        services(old, fine);

        PricePolicyService.Published result = service.publish(" Taxas novas. ", UUID.randomUUID());

        assertThat(result.version()).isEqualTo(3);
        assertThat(result.servicesUpdated()).isEqualTo(1);
        assertThat(result.professionalsNotified()).isEqualTo(1);
        assertThat(old.getPrice()).isEqualByComparingTo("30.00");
        ArgumentCaptor<PriceChangeNotice> saved = ArgumentCaptor.forClass(PriceChangeNotice.class);
        verify(notices, times(1)).save(saved.capture());
        PriceChangeNotice n = saved.getValue();
        assertThat(n.getServiceItemId()).isEqualTo(old.getId());
        assertThat(n.getPolicyVersion()).isEqualTo(3);
        assertThat(n.getOldPrice()).isEqualByComparingTo("30.00");
        assertThat(n.getNewPrice()).isEqualByComparingTo("32.90");
        assertThat(n.getAppliesAt()).isEqualTo(now.plusDays(7));
        verify(items, never()).save(any());
        verify(push).notifyUser(eq(pro), eq("Seus preços vão mudar em 25/12"), contains("Termos"),
                eq(Map.of("type", "PRICE_POLICY", "policyVersion", "3")));
        verify(mail).send(eq("pro@exemplo.com"), anyString(), contains("Taxas novas."));
    }

    @Test
    @DisplayName("quem nao tem preco que muda nao recebe aviso; o preview conta sem gravar nada")
    void unchangedIsNotNotified() {
        services(current("40.00"));
        assertThat(service.publish("x", null).professionalsNotified()).isZero();
        verifyNoInteractions(push, mail);
        verify(notices, never()).save(any());

        services(legacy("30.00"), current("40.00"));
        PricePolicyService.Preview preview = service.preview();
        assertThat(preview.servicesTotal()).isEqualTo(2);
        assertThat(preview.servicesToUpdate()).isEqualTo(1);
        assertThat(preview.legacyWithoutSplit()).isEqualTo(1);
        assertThat(preview.professionalsToNotify()).isEqualTo(1);
        assertThat(preview.examples()).hasSize(1);
        verify(notices, never()).save(any());
    }

    @Test
    @DisplayName("DEC-413: a conta ficou ativa — o prazo comeca sozinho; conta de outro ou falha nao derruba nada")
    void accountActive() {
        services(legacy("30.00"));
        service.onAccountActive(new PaymentAccountActivatedEvent(pro));
        verify(notices).save(any());
        verify(push).notifyUser(eq(pro), anyString(), anyString(), eq(Map.of("type", "PRICE_POLICY", "policyVersion", "0")));

        service.onAccountActive(new PaymentAccountActivatedEvent(UUID.randomUUID()));
        verify(notices, times(1)).save(any());

        when(items.findByProfessionalId(pro)).thenThrow(new IllegalStateException("banco fora"));
        assertThatCode(() -> service.onAccountActive(new PaymentAccountActivatedEvent(pro))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("aviso ja aberto: com o mesmo preco fica como esta (o prazo nao recomeca); com outro preco, e trocado")
    void openNoticeIsKeptOrReplaced() {
        ServiceItem old = legacy("30.00");
        services(old);
        PriceChangeNotice same = notice(old, "32.90");
        when(notices.findOpen(pro)).thenReturn(List.of(same));
        assertThat(service.publish("x", null).professionalsNotified()).isZero();
        assertThat(same.getCanceledAt()).isNull();

        PriceChangeNotice other = notice(old, "31.90");
        when(notices.findOpen(pro)).thenReturn(List.of(other));
        assertThat(service.publish("x", null).professionalsNotified()).isEqualTo(1);
        assertThat(other.getCanceledAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("falha no push ou no e-mail nao desfaz a publicacao")
    void notificationFailuresAreSwallowed() {
        services(legacy("30.00"));
        doThrow(new IllegalStateException("push fora")).when(push).notifyUser(any(), anyString(), anyString(), any());
        doThrow(new IllegalStateException("smtp fora")).when(mail).send(anyString(), anyString(), anyString());
        assertThat(service.publish("x", null).professionalsNotified()).isEqualTo(1);
    }

    @Test
    @DisplayName("data X: o preco novo entra e ele segue recebendo o mesmo; se ele mudou o servico antes, vale o dele; servico apagado, cancela")
    void applyDue() {
        ServiceItem untouched = legacy("30.00");
        ServiceItem reviewed = legacy("30.00");
        PriceChangeNotice a = notice(untouched, "32.90");
        PriceChangeNotice b = notice(reviewed, "32.90");
        PriceChangeNotice gone = notice(legacy("20.00"), "22.90");
        services(untouched, reviewed);
        BigDecimal wants = new BigDecimal("35.00");
        BigDecimal his = PriceSplit.clientPriceFor(wants);
        reviewed.reprice(his, wants, wants);
        when(notices.findDue(now)).thenReturn(List.of(a, b, gone));

        assertThat(service.applyDue()).isEqualTo(1);

        assertThat(untouched.getPrice()).isEqualByComparingTo("32.90");
        assertThat(untouched.getClientPrice()).isEqualByComparingTo("32.90");
        assertThat(untouched.getProReceives()).isEqualByComparingTo("30.00");
        assertThat(a.getAppliedAt()).isEqualTo(now);
        assertThat(reviewed.getPrice()).isEqualByComparingTo(his);
        assertThat(b.getCanceledAt()).isEqualTo(now);
        assertThat(b.getAppliedAt()).isNull();
        assertThat(gone.getCanceledAt()).isEqualTo(now);
    }

    @Test
    @DisplayName("GET: traz os precos que mudam e a data X; ler so registra; servico revisado sai da lista; sem nada, acknowledged e vazio")
    void statusAndAcknowledge() {
        ServiceItem old = legacy("30.00");
        services(old);
        when(notices.findOpen(pro)).thenReturn(List.of(notice(old, "32.90")));

        PricePolicyService.Status s = service.status(pro);
        assertThat(s.version()).isZero();
        assertThat(s.summary()).isNotBlank();
        assertThat(s.acknowledged()).isFalse();
        assertThat(s.blocked()).isFalse();
        assertThat(s.deadlineAt()).isEqualTo(now.plusDays(6));
        assertThat(s.daysLeft()).isEqualTo(6);
        assertThat(s.changes()).singleElement().satisfies(c -> {
            assertThat(c.oldPrice()).isEqualByComparingTo("30.00");
            assertThat(c.newPrice()).isEqualByComparingTo("32.90");
            assertThat(c.proReceives()).isEqualByComparingTo("30.00");
        });

        PricePolicyService.Status read = service.acknowledge(pro, 0);
        assertThat(read.acknowledged()).isTrue();
        assertThat(read.acknowledgedAt()).isEqualTo(now);
        assertThat(read.changes()).hasSize(1);
        assertThat(old.getPrice()).isEqualByComparingTo("30.00");

        old.reprice(new BigDecimal("32.90"), new BigDecimal("30.00"), new BigDecimal("30.00"));
        assertThat(service.status(pro).changes()).isEmpty();
        assertThat(service.status(pro).acknowledged()).isTrue();
    }

    @Test
    @DisplayName("ler uma versao que nao existe: 404; sem aviso aberto: 409")
    void acknowledgeErrors() {
        when(jdbc.queryForObject(eq("SELECT count(*) FROM price_policy WHERE version = ?"), eq(Integer.class), eq(9))).thenReturn(0);
        assertThatThrownBy(() -> service.acknowledge(pro, 9))
                .isInstanceOfSatisfying(PricePolicyException.class, e -> assertThat(e.getCode()).isEqualTo("PRICE_POLICY_NOT_FOUND"));
        assertThatThrownBy(() -> service.acknowledge(pro, 0))
                .isInstanceOfSatisfying(PricePolicyException.class, e -> assertThat(e.getCode()).isEqualTo("PRICE_POLICY_NOTHING_TO_ACK"));
    }

    @Test
    @DisplayName("o ciclo do agendador nunca lanca")
    void schedulerNeverThrows() {
        PriceChangeScheduler scheduler = new PriceChangeScheduler(service);
        scheduler.runCycle();
        verify(notices).findDue(now);
        when(notices.findDue(now)).thenThrow(new IllegalStateException("banco fora"));
        assertThatCode(scheduler::runCycle).doesNotThrowAnyException();
    }
}
