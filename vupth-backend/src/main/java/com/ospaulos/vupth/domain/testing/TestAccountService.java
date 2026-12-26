package com.ospaulos.vupth.domain.testing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.api.establishment.dto.request.EstablishmentQuickCreateRequest;
import com.ospaulos.vupth.api.establishment.usecase.DeleteEstablishmentUseCase;
import com.ospaulos.vupth.api.establishment.usecase.QuickCreateEstablishmentUseCase;
import com.ospaulos.vupth.api.user.policy.PasswordPolicy;
import com.ospaulos.vupth.api.user.usecase.profile.DeleteAccountUseCase;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Direction;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Owner;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Part;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.PartType;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Type;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.model.CampaignType;
import com.ospaulos.vupth.domain.campaign.model.CampaignVisibility;
import com.ospaulos.vupth.domain.campaign.model.CouponCredit;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.repository.CouponCreditRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.EstablishmentStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.ServiceType;
import com.ospaulos.vupth.domain.payment.PaymentAccountActivatedEvent;
import com.ospaulos.vupth.domain.payment.PaymentMethod;
import com.ospaulos.vupth.domain.payment.PaymentStatus;
import com.ospaulos.vupth.domain.payment.model.PaymentAccount;
import com.ospaulos.vupth.domain.payment.repository.PaymentAccountRepository;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.terms.service.TermsReadingService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEvent;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEventRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * conta-de-teste-do-saldo (18/12): um profissional de teste com conta de recebimento ativa (ficticia) e cinco cortes pagos, para o
 * Maestro conferir o Saldo, o Extrato e o aviso de preco. Chamar de novo apaga a conta anterior e monta outra igual.
 *
 * <p><b>Nunca na producao:</b> o bean so existe com {@code vupth.test-seed.enabled=true}, que so o perfil de staging e os testes ligam.
 * Com o Asaas conectado, recusa: a carteira e ficticia e uma cobranca de verdade falharia.</p>
 *
 * <p>{@link #EXPECTED} e escrito a mao, sem usar a conta do app: e contra ele que o Maestro compara a tela.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "vupth.test-seed", name = "enabled", havingValue = "true")
public class TestAccountService {

    /** Dominio reservado: nenhum e-mail sai para ele (ReservedEmailDomains). */
    public static final String EMAIL = "conta-teste-saldo@example.com";
    static final String CLIENT_EMAIL = "conta-teste-cliente@example.com";
    static final String CAMPAIGN_CODE = "TESTE-SALDO";
    private static final String PREFIX = "teste_saldo_";
    /** Qualquer numero fixo: dois acionamentos ao mesmo tempo esperam um pelo outro. */
    private static final long LOCK = 4_120_018L;

    private static final BigDecimal PRICE = new BigDecimal("32.90");
    private static final BigDecimal PRO = new BigDecimal("30.00");
    private static final BigDecimal DISCOUNT = new BigDecimal("10.00");
    private static final BigDecimal SPLIT_WITH_COUPON = new BigDecimal("20.91");
    private static final BigDecimal COUPON_CREDIT = new BigDecimal("9.09");
    private static final BigDecimal FINE = new BigDecimal("5.00");
    private static final BigDecimal DEBT = new BigDecimal("2.90");

    private static final List<AttendanceStatus> LIVE = List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.IN_PROGRESS,
            AttendanceStatus.PAUSED, AttendanceStatus.PROCESSING, AttendanceStatus.LATE, AttendanceStatus.INTENTION);

    /** Uma linha esperada do Extrato, na ordem da tela (a mais nova primeiro). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ExpectedLine(@JsonProperty("client_first_name") String clientFirstName, @JsonProperty("type") Type type,
                               @JsonProperty("direction") Direction direction, @JsonProperty("amount") BigDecimal amount,
                               @JsonProperty("paid_outside") Boolean paidOutside, @JsonProperty("paid_amount") BigDecimal paidAmount,
                               @JsonProperty("discount") BigDecimal discount, @JsonProperty("parts") List<Part> parts) {}

    public record Expected(@JsonProperty("balance") BigDecimal balance, @JsonProperty("to_receive") BigDecimal toReceive,
                           @JsonProperty("to_pay") BigDecimal toPay, @JsonProperty("statement") List<ExpectedLine> statement) {}

    public record Created(UUID professionalId, UUID establishmentId) {}

    public static final Expected EXPECTED = new Expected(new BigDecimal("113.81"), COUPON_CREDIT, DEBT, List.of(
            new ExpectedLine("Elisa", Type.SPLIT_CANCELED, Direction.OUT, PRO, null, null, null, null),
            cut("Elisa", PRO, false, PRICE, null, mine(PRO), app(PartType.APP_FEE, "2.90")),
            cut("Diego", PRICE, true, PRICE, null, mine(PRO), app(PartType.APP_FEE, "2.90")),
            cut("Ana", PRO, false, new BigDecimal("37.90"), null, mine(PRO), app(PartType.APP_FEE, "2.90"),
                    app(PartType.PENALTY, "5.00")),
            cut("Carla", SPLIT_WITH_COUPON, false, new BigDecimal("22.90"), DISCOUNT, mine(SPLIT_WITH_COUPON),
                    app(PartType.APP_FEE, "1.99")),
            cut("Bruno", PRO, false, PRICE, null, mine(PRO), app(PartType.APP_FEE, "2.90"))));

    private final UserRepository users;
    private final EstablishmentRepository establishments;
    private final ServiceItemRepository serviceItems;
    private final AttendanceRepository attendances;
    private final CampaignRepository campaigns;
    private final CouponCreditRepository couponCredits;
    private final ProfessionalDebtRepository debts;
    private final ClientPenaltyEventRepository penalties;
    private final PaymentAccountRepository paymentAccounts;
    private final AsaasEventRepository asaasEvents;
    private final QuickCreateEstablishmentUseCase createEstablishment;
    private final DeleteEstablishmentUseCase deleteEstablishment;
    private final DeleteAccountUseCase deleteAccount;
    private final TermsReadingService termsReading;
    private final PaymentGatewayService gateway;
    private final AsaasProperties asaas;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final EntityManager em;
    private final JdbcTemplate jdbc;

    /** Monta a conta, com a senha informada. O aviso de preco sai depois do commit, pela mesma regra da conta de verdade. */
    @Transactional
    public Created create(String password) {
        PasswordPolicy.check(password);
        if (gateway.connected()) {
            throw new AsaasException(HttpStatus.CONFLICT, "TEST_ACCOUNT_ASAAS_CONNECTED",
                    "O Asaas está conectado. Desligue a conexão antes de criar a conta de teste.");
        }
        jdbc.queryForList("SELECT pg_advisory_xact_lock(?)", LOCK);
        users.findByEmail(EMAIL).ifPresent(this::retire);

        BaseUser user = newUser(EMAIL, "Paulo", password);
        user.addOwnerProfile();
        user.addProfessionalProfile();
        UUID id = users.save(user).getId();
        em.flush(); // a leitura dos termos vai por SQL: a linha do usuario precisa existir
        termsReading.markReadOnSignup(id);

        UUID establishmentId = createEstablishment.execute(id,
                new EstablishmentQuickCreateRequest("Loja de teste do Saldo", ServiceType.BARBER)).id();
        Establishment establishment = establishments.findById(establishmentId).orElseThrow();
        Professional professional = em.find(Professional.class, id);
        professional.setEstablishment(establishment);
        professional.setSpecialty("Teste");

        ServiceItem service = service(professional, "Corte", PRICE);
        service.reprice(PRICE, PRO, PRO);
        serviceItems.save(service);
        // preco de antes da taxa: sem a divisao, o aviso de preco o leva a 32,90 e ele continua recebendo 30,00
        serviceItems.save(service(professional, "Corte antigo", PRO));

        paidCuts(professional, establishment, service);

        paymentAccounts.save(new PaymentAccount(id, PREFIX + id, PREFIX + id, asaas.mode(), "teste", OffsetDateTime.now(), null, true));
        events.publishEvent(new PaymentAccountActivatedEvent(id));
        log.info("[TestAccount] conta de teste do Saldo criada — professional={} establishment={}", id, establishmentId);
        return new Created(id, establishmentId);
    }

    private void paidCuts(Professional professional, Establishment establishment, ServiceItem service) {
        UUID proId = professional.getId();

        // 1. pelo app: pagou 32,90, o split e 30,00
        viaApp(cutOf(professional, establishment, service, "Bruno", 5), PRO);

        // 2. com cupom de 10,00: pagou 22,90 e chegam 20,91 (menos a tarifa do Pix); o app deve 9,09
        Attendance coupon = cutOf(professional, establishment, service, "Carla", 4);
        Campaign campaign = campaign();
        coupon.setCouponCampaignId(campaign.getId());
        coupon.setDiscount(DISCOUNT);
        coupon.setCouponCountedAt(coupon.getEndTime());
        viaApp(coupon, SPLIT_WITH_COUPON);
        couponCredits.save(new CouponCredit(campaign.getId(), coupon.getId(), proId, COUPON_CREDIT, coupon.getEndTime()));

        // 3. com multa de 5,00, que e do app: pagou 37,90
        Attendance fined = cutOf(professional, establishment, service, null, 3);
        fined.setClient(client().getClient());
        viaApp(fined, PRO);
        ClientPenaltyEvent fine = new ClientPenaltyEvent(fined.getClient(), PenaltyType.LATE_ARRIVAL, null, 0, FINE);
        fine.setChargedAttendanceId(fined.getId());
        penalties.save(fine);

        // 4. por fora: recebeu 32,90 e deve 2,90 ao app
        Attendance outside = cutOf(professional, establishment, service, "Diego", 2);
        outside.setPaymentMethod(PaymentMethod.DINHEIRO);
        outside.setPaymentMarkedBy(proId);
        outside.setReceivedAmount(PRICE);
        attendances.save(outside);
        debts.save(new ProfessionalDebt(proId, outside.getId(), DEBT, DebtOrigin.PAID_OUTSIDE, false, outside.getEndTime()));

        // 5. pelo app, e depois o Asaas cancelou o split
        Attendance canceled = cutOf(professional, establishment, service, "Elisa", 1);
        viaApp(canceled, PRO);
        AsaasEvent event = new AsaasEvent();
        event.setId(UUID.randomUUID());
        event.setEventId(PREFIX + "evt_" + canceled.getId());
        event.setEvent(ProfessionalBalanceService.SPLIT_CANCELLED_EVENT);
        event.setPaymentId(canceled.getAsaasPaymentId());
        event.setExternalReference(canceled.getId().toString());
        event.setValue(PRICE);
        event.setReceivedAt(canceled.getEndTime().plusSeconds(1));
        asaasEvents.save(event);
    }

    /** Um corte pago que terminou ha {@code order} x 20 minutos; no dia 1o, de madrugada, encosta no comeco do mes (o periodo padrao). */
    private static Attendance cutOf(Professional professional, Establishment establishment, ServiceItem service, String guest, int order) {
        OffsetDateTime monthStart = BusinessClock.at(BusinessClock.today().withDayOfMonth(1), LocalTime.MIDNIGHT);
        OffsetDateTime end = endOf(OffsetDateTime.now(), monthStart, order);
        Attendance a = new Attendance();
        a.setProfessional(professional);
        a.setEstablishment(establishment);
        a.setGuestName(guest);
        a.setServiceItems(new ArrayList<>(List.of(service)));
        a.setScheduledTime(end.minusMinutes(service.getEstimatedMinutes()));
        a.setStartTime(a.getScheduledTime());
        a.setEndTime(end);
        a.setStatus(AttendanceStatus.FINISHED);
        a.setPaymentStatus(PaymentStatus.PAID);
        a.setPaymentConfirmedAt(end);
        a.setTest(true);
        return a;
    }

    static OffsetDateTime endOf(OffsetDateTime now, OffsetDateTime monthStart, int order) {
        OffsetDateTime end = now.minusMinutes(20L * order);
        // 2 s entre um e outro: o aviso do split cancelado cai 1 s depois do corte dele
        return end.isBefore(monthStart) ? monthStart.plusSeconds(2L * (5 - order)) : end;
    }

    private void viaApp(Attendance a, BigDecimal split) {
        a.setPaymentMethod(PaymentMethod.PIX);
        a.setAsaasPaymentId(PREFIX + UUID.randomUUID());
        a.setAsaasMode(asaas.mode());
        a.setAsaasStatus("RECEIVED");
        a.setAsaasSplitAmount(split);
        attendances.save(a);
    }

    private static ServiceItem service(Professional professional, String name, BigDecimal price) {
        ServiceItem item = new ServiceItem();
        item.setServiceItemType(ServiceItemType.CORTE_TESOURA);
        item.setCustomName(name);
        item.setPrice(price);
        item.setClientPrice(price);
        item.setEstimatedMinutes(30);
        item.setProfessional(professional);
        return item;
    }

    /** O cliente da multa (ela precisa de um cliente com conta). Fica de uma vez para a outra; ninguem tem a senha dele. */
    private BaseUser client() {
        return users.findByEmail(CLIENT_EMAIL).orElseGet(() -> {
            BaseUser user = newUser(CLIENT_EMAIL, "Ana", UUID.randomUUID().toString());
            user.addClientProfile();
            return users.save(user);
        });
    }

    private BaseUser newUser(String email, String firstName, String password) {
        BaseUser user = new BaseUser(email);
        user.setFirstName(firstName);
        user.setLastName("Teste");
        user.setPassword(encoder.encode(password));
        return user;
    }

    /** So da nome ao reembolso do cupom: privada, desligada e ja encerrada, ninguem a resgata. */
    private Campaign campaign() {
        return campaigns.findByCodeIgnoreCase(CAMPAIGN_CODE).orElseGet(() -> {
            OffsetDateTime now = OffsetDateTime.now();
            Campaign c = new Campaign();
            c.setId(UUID.randomUUID());
            c.setCode(CAMPAIGN_CODE);
            c.setName("Cupom de teste do Saldo");
            c.setType(CampaignType.DISCOUNT);
            c.setVisibility(CampaignVisibility.PRIVATE);
            c.setValueAmount(DISCOUNT);
            c.setStartsAt(now.minusDays(2));
            c.setEndsAt(now.minusDays(1));
            c.setActive(false);
            return campaigns.save(c);
        });
    }

    /**
     * Apaga a conta de teste anterior pelo caminho de sempre (a loja e depois a conta) e o que ela deixaria nos totais do Painel da
     * dev: o credito do cupom, a divida e o aviso do split cancelado. So toca no que e da conta de teste.
     */
    private void retire(BaseUser old) {
        UUID id = old.getId();
        String temporary = UUID.randomUUID().toString();
        old.setPassword(encoder.encode(temporary));
        users.save(old);
        for (Establishment e : establishments.findByOwnerId(id)) {
            List<Attendance> live = attendances.findByEstablishment_IdAndStatusIn(e.getId(), LIVE);
            live.forEach(a -> a.setStatus(AttendanceStatus.CANCELLED));
            attendances.saveAll(live);
            if (e.getStatus() != EstablishmentStatus.REMOVED) {
                deleteEstablishment.execute(id, e.getId(), temporary);
            }
            e.setOwner(null);
            establishments.save(e);
        }
        old.getOwner().getEstablishments().clear();
        em.flush();
        deleteAccount.execute(id, temporary);
        em.flush();
        jdbc.update("DELETE FROM asaas_event WHERE event_id LIKE ? AND external_reference IN "
                + "(SELECT CAST(a.id AS varchar) FROM attendance a WHERE a.professional_id = ?)", PREFIX + "%", id);
        jdbc.update("DELETE FROM coupon_credit WHERE beneficiary_id = ? AND paid_at IS NULL", id);
        jdbc.update("DELETE FROM professional_debt WHERE professional_id = ?", id);
        jdbc.update("DELETE FROM price_change_notice WHERE professional_id = ?", id);
        jdbc.update("DELETE FROM payment_account WHERE user_id = ?", id);
        em.clear();
    }

    private static ExpectedLine cut(String client, BigDecimal amount, boolean outside, BigDecimal paid, BigDecimal discount, Part... parts) {
        return new ExpectedLine(client, Type.CUT, Direction.IN, amount, outside, paid, discount, List.of(parts));
    }

    private static Part mine(BigDecimal amount) {
        return new Part(PartType.SERVICE, Owner.PROFESSIONAL, amount);
    }

    private static Part app(PartType type, String amount) {
        return new Part(type, Owner.APP, new BigDecimal(amount));
    }
}
