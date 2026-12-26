package com.ospaulos.vupth.domain.payment;

import com.ospaulos.vupth.api.payment.dto.request.PixKeyRequest;
import com.ospaulos.vupth.api.payment.dto.response.PaymentResponse;
import com.ospaulos.vupth.api.payment.dto.response.PendingPaymentsResponse;
import com.ospaulos.vupth.api.payment.dto.response.ProfessionalPendingPaymentsResponse;
import com.ospaulos.vupth.domain.address.model.Address;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.model.EstablishmentAddress;
import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.payment.exception.PaymentAccessDeniedException;
import com.ospaulos.vupth.domain.payment.exception.PaymentInvalidStatusException;
import com.ospaulos.vupth.domain.payment.exception.PaymentNotAvailableException;
import com.ospaulos.vupth.domain.payment.exception.PaymentPendingException;
import com.ospaulos.vupth.domain.payment.exception.PixKeyInvalidException;
import com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException;
import com.ospaulos.vupth.domain.payment.service.PaymentService;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Unit tests — o pagamento como flag do atendimento (pagamento-pix, contrato + adendos 1, 2 e 3). */
class PaymentServiceTest {

    private AttendanceRepository attendanceRepository;
    private com.ospaulos.vupth.domain.user.repository.UserRepository userRepository;
    private ClientPenaltyEventRepository penaltyRepository;
    private PaymentService service;
    private com.ospaulos.vupth.infrastructure.config.AppPix appPixForPenalties;

    private final UUID clientId = UUID.randomUUID();
    private final UUID professionalId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID strangerId = UUID.randomUUID();
    private Professional professional;
    private Client client;
    private Establishment establishment;

    @BeforeEach
    void setUp() {
        appPixForPenalties = new com.ospaulos.vupth.infrastructure.config.AppPix("+5511988887777", "VUPTH", "SAO PAULO");
        attendanceRepository = mock(AttendanceRepository.class);
        userRepository = mock(com.ospaulos.vupth.domain.user.repository.UserRepository.class);
        penaltyRepository = mock(ClientPenaltyEventRepository.class);
        service = new PaymentService(attendanceRepository, penaltyRepository, userRepository);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "appPix", appPixForPenalties);
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of());

        professional = new Professional(user("Beto"));
        professional.setId(professionalId);
        client = new Client(user("Ana"));
        client.setId(clientId);
        Owner owner = new Owner(user("Dona"));
        owner.setId(ownerId);
        establishment = new Establishment();
        establishment.setId(UUID.randomUUID());
        establishment.setName("Loja");
        establishment.setOwner(owner);
    }

    private static BaseUser user(String name) {
        BaseUser u = new BaseUser("x@y.com");
        u.setFirstName(name);
        return u;
    }

    private Attendance attendance(AttendanceStatus status, PaymentStatus payment) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setClient(client);
        a.setProfessional(professional);
        a.setEstablishment(establishment);
        a.setStatus(status);
        a.setTotalValue(new BigDecimal("40.00"));
        a.setPaymentStatus(payment);
        a.setEndTime(OffsetDateTime.now());
        when(attendanceRepository.findById(a.getId())).thenReturn(Optional.of(a));
        when(attendanceRepository.lockById(a.getId())).thenReturn(Optional.of(a));
        return a;
    }

    private void withPixKey() {
        professional.getBaseUser().setPixKeyType(PixKeyType.EMAIL);
        professional.getBaseUser().setPixKey("beto@mail.com");
        professional.getBaseUser().setPixHolderName("Beto");
    }

    // ─── nasce na criacao ───

    @Test
    @DisplayName("O atendimento nasce PENDING; cancelado ou retirado ainda pendente sai como null")
    void bornPendingAndEffective() {
        Attendance a = new Attendance();
        a.onCreate();
        assertThat(a.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);

        a.setStatus(AttendanceStatus.CANCELLED);
        assertThat(a.getEffectivePaymentStatus()).isNull();
        a.setStatus(AttendanceStatus.REMOVED);
        a.setPaymentStatus(PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(a.getEffectivePaymentStatus()).isEqualTo(PaymentStatus.AWAITING_CONFIRMATION);
        a.setStatus(null);
        a.setPaymentStatus(PaymentStatus.PENDING);
        assertThat(a.getEffectivePaymentStatus()).isEqualTo(PaymentStatus.PENDING);

        Attendance paid = new Attendance();
        paid.setPaymentStatus(PaymentStatus.PAID);
        paid.onCreate();
        assertThat(paid.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    // ─── a chave ───

    @Test
    @DisplayName("Chave: salva normalizada; tipo errado ou nome fora de 1..25 da 422; GET sem chave 404; DELETE limpa")
    void pixKey() {
        when(userRepository.findById(professionalId)).thenReturn(Optional.of(professional.getBaseUser()));

        var saved = service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.PHONE, "(11) 98765-4321", " Beto "));
        assertThat(saved.key()).isEqualTo("+5511987654321");
        assertThat(saved.holderName()).isEqualTo("Beto");
        assertThat(service.getPixKey(professionalId).keyType()).isEqualTo(PixKeyType.PHONE);

        assertThatThrownBy(() -> service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.CPF, "123", "Beto")))
                .isInstanceOf(PixKeyInvalidException.class);
        assertThatThrownBy(() -> service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.EMAIL, "b@m.com", "  ")))
                .isInstanceOf(PixKeyInvalidException.class);
        assertThatThrownBy(() -> service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.EMAIL, "b@m.com", null)))
                .isInstanceOf(PixKeyInvalidException.class);
        assertThatThrownBy(() -> service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.EMAIL, "b@m.com", "x".repeat(26))))
                .isInstanceOf(PixKeyInvalidException.class);

        service.deletePixKey(professionalId);
        assertThat(professional.getBaseUser().getPixKey()).isNull();
        assertThatThrownBy(() -> service.getPixKey(professionalId)).isInstanceOf(PixKeyNotSetException.class);

        when(userRepository.findById(strangerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getPixKey(strangerId))
                .isInstanceOf(com.ospaulos.vupth.domain.user.exception.NotFoundUserException.class);
    }

    // ─── o pagamento ───

    @Test
    @DisplayName("GET: valor = servicos + multas, com o copia-e-cola; leem cliente, profissional e dono")
    void getPaymentWithKeyAndPenalties() {
        withPixKey();
        Address address = new Address();
        address.setCity("Campinas");
        EstablishmentAddress ea = new EstablishmentAddress(address);
        establishment.getAddresses().add(ea);
        Attendance a = attendance(AttendanceStatus.SCHEDULED, PaymentStatus.PENDING);
        ClientPenaltyEvent penalty = new ClientPenaltyEvent(client, PenaltyType.values()[0], null, 0, new BigDecimal("5.00"));
        penalty.setChargedAttendanceId(a.getId());
        ClientPenaltyEvent zero = new ClientPenaltyEvent(client, PenaltyType.values()[0], null, 0, BigDecimal.ZERO);
        zero.setChargedAttendanceId(a.getId());
        ClientPenaltyEvent noAmount = new ClientPenaltyEvent(client, PenaltyType.values()[0], null, 0);
        noAmount.setChargedAttendanceId(a.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any()))
                .thenReturn(List.of(penalty, zero, noAmount));

        PaymentResponse r = service.getPayment(a.getId(), clientId);

        assertThat(r.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(r.servicesValue()).isEqualByComparingTo("40");
        assertThat(r.penaltiesValue()).isEqualByComparingTo("5");
        assertThat(r.amount()).isEqualByComparingTo("45");
        // fase de testes sem gateway (DEC-85, o padrao): o Pix do profissional leva o total (40,00 + 5,00)
        assertThat(r.pixCopyPaste()).contains("beto@mail.com").contains("540545.00").contains("CAMPINAS");
        assertThat(r.penaltyPixCopyPaste()).isNull();
        assertThat(r.holderName()).isEqualTo("Beto");
        assertThat(r.keyType()).isEqualTo(PixKeyType.EMAIL);
        assertThat(r.pixOwner()).isEqualTo("PROFESSIONAL");
        assertThat(service.getPayment(a.getId(), professionalId).status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(service.getPayment(a.getId(), ownerId).status()).isEqualTo(PaymentStatus.PENDING);
        assertThatThrownBy(() -> service.getPayment(a.getId(), strangerId)).isInstanceOf(PaymentAccessDeniedException.class);
    }

    @Test
    @DisplayName("DEC-65/129: profissional sem chave -> a chave do dono so sai se ele oferecer (pix_owner OWNER); com a dele, vale a dele")
    void ownerKeyIsTheAlternative() {
        BaseUser dona = establishment.getOwner().getBaseUser();
        dona.setPixKeyType(PixKeyType.EMAIL);
        dona.setPixKey("dona@mail.com");
        dona.setPixHolderName("Dona");
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);

        PaymentResponse notOffered = service.getPayment(a.getId(), clientId);
        assertThat(notOffered.pixCopyPaste()).as("padrao desligado: nenhum Pix, so o ja paguei").isNull();
        assertThat(notOffered.pixKey()).isNull();
        assertThat(notOffered.pixOwner()).isNull();

        professional.setOffersOwnerPix(true);
        PaymentResponse r = service.getPayment(a.getId(), clientId);
        assertThat(r.pixCopyPaste()).contains("dona@mail.com");
        assertThat(r.holderName()).isEqualTo("Dona");
        assertThat(r.pixOwner()).isEqualTo("OWNER");

        withPixKey();
        PaymentResponse own = service.getPayment(a.getId(), clientId);
        assertThat(own.pixCopyPaste()).contains("beto@mail.com");
        assertThat(own.pixOwner()).isEqualTo("PROFESSIONAL");
    }

    @Test
    @DisplayName("pix-so-confirma: o interruptor do Pix do dono nasce desligado, liga e desliga; profissional inexistente 404")
    void ownerPixSwitch() {
        var repo = mock(com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "professionalRepository", repo);
        when(repo.findById(professionalId)).thenReturn(Optional.of(professional));

        assertThat(service.ownerPixOffered(professionalId)).isFalse();
        assertThat(service.setOwnerPixOffered(professionalId, true)).isTrue();
        assertThat(service.ownerPixOffered(professionalId)).isTrue();
        assertThat(service.setOwnerPixOffered(professionalId, false)).isFalse();
        verify(repo, times(2)).save(professional);

        UUID missing = UUID.randomUUID();
        when(repo.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ownerPixOffered(missing))
                .isInstanceOf(com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException.class);
    }

    private com.ospaulos.vupth.domain.payment.service.PaymentGatewayService gatewayMock() {
        var gateway = mock(com.ospaulos.vupth.domain.payment.service.PaymentGatewayService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "gateway", gateway);
        return gateway;
    }

    private Attendance gatewayPaid(String asaasStatus) {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        a.setAsaasPaymentId("pay_1");
        a.setAsaasStatus(asaasStatus);
        return a;
    }

    @Test
    @DisplayName("estorno-asaas-casos: estorno total de cobranca paga grava o motivo e devolve a multa a pendente; cobranca aberta, ja estornada ou sem Asaas: 409; sem motivo: 422")
    void refundRules() {
        var gateway = gatewayMock();
        Attendance paid = gatewayPaid("RECEIVED");
        var penalty = new com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent();
        penalty.setChargedAttendanceId(paid.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(penalty));

        var result = service.refund(paid.getId(), com.ospaulos.vupth.domain.payment.RefundReason.PROFESSIONAL_NO_SHOW);

        verify(gateway).refundCharge(paid);
        assertThat(paid.getRefundedAt()).isNotNull();
        assertThat(paid.getPaymentStatus()).as("o dinheiro voltou ao cliente").isEqualTo(PaymentStatus.REFUNDED);
        assertThat(paid.getPaymentStatus().isOpen()).as("estornado nao deve nada").isFalse();
        assertThat(paid.getRefundReason()).isEqualTo(com.ospaulos.vupth.domain.payment.RefundReason.PROFESSIONAL_NO_SHOW);
        assertThat(penalty.getChargedAttendanceId()).as("a multa volta a pendente: o cliente segue devendo").isNull();
        assertThat(result.penaltiesReleased()).isEqualTo(1);
        assertThatThrownBy(() -> service.refund(paid.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED))
                .hasMessageContaining("já foi estornado");

        Attendance open = gatewayPaid("PENDING");
        assertThatThrownBy(() -> service.refund(open.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED))
                .hasMessageContaining("se cancela");
        Attendance manual = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        assertThatThrownBy(() -> service.refund(manual.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED))
                .hasMessageContaining("não foi pago pelo Asaas");
        Attendance another = gatewayPaid("CONFIRMED");
        assertThatThrownBy(() -> service.refund(another.getId(), null)).hasMessageContaining("por que");
        verify(gateway, times(1)).refundCharge(any());
        assertThatThrownBy(() -> service.refund(UUID.randomUUID(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED))
                .isInstanceOf(com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException.class);
    }

    @Test
    @DisplayName("estorno-pelo-aviso-do-asaas: o aviso grava o estorno com o efeito do normal, uma vez so, sem chamar o Asaas")
    void gatewayNoticeRecordsTheRefund() {
        var gateway = gatewayMock();
        Attendance lost = gatewayPaid("RECEIVED"); // o app pediu e a resposta se perdeu, ou o estorno foi feito no proprio Asaas
        var penalty = new com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent();
        penalty.setChargedAttendanceId(lost.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(penalty));

        assertThat(service.onGatewayEvent(lost.getId(), "pay_1", "REFUND_IN_PROGRESS", false)).isFalse();
        assertThat(lost.getRefundedAt()).as("em andamento ainda nao e estorno").isNull();

        assertThat(service.onGatewayEvent(lost.getId(), "pay_1", "REFUNDED", false)).isFalse();
        assertThat(lost.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(lost.getRefundReason()).as("o motivo nao e conhecido").isNull();
        assertThat(penalty.getChargedAttendanceId()).as("a multa volta a pendente").isNull();
        OffsetDateTime first = lost.getRefundedAt();
        assertThat(first).isNotNull();

        // aviso repetido: nada muda, nem a multa que ja foi para outro atendimento
        UUID next = UUID.randomUUID();
        penalty.setChargedAttendanceId(next);
        service.onGatewayEvent(lost.getId(), "pay_1", "REFUNDED", false);
        assertThat(lost.getRefundedAt()).isEqualTo(first);
        assertThat(penalty.getChargedAttendanceId()).isEqualTo(next);
        verify(gateway, times(1)).recordRefund(lost, "REFUNDED");
        verify(gateway, never()).refundCharge(any());
        // e o segundo toque do ADMIN recebe "ja foi estornado"
        assertThatThrownBy(() -> service.refund(lost.getId(), com.ospaulos.vupth.domain.payment.RefundReason.DISPUTED))
                .hasMessageContaining("já foi estornado");
    }

    @Test
    @DisplayName("estorno-pelo-aviso-do-asaas: depois da resposta o aviso nao mexe no motivo; quitado a mao, so o do Asaas voltou e segue PAID")
    void gatewayNoticeAfterTheAnswerAndDoublePayment() {
        var gateway = gatewayMock();
        Attendance answered = gatewayPaid("RECEIVED");
        service.refund(answered.getId(), com.ospaulos.vupth.domain.payment.RefundReason.CLIENT_CANCELLED);
        service.onGatewayEvent(answered.getId(), "pay_1", "REFUNDED", false);
        assertThat(answered.getRefundReason()).isEqualTo(com.ospaulos.vupth.domain.payment.RefundReason.CLIENT_CANCELLED);
        verify(gateway, never()).recordRefund(any(), any());

        Attendance manual = gatewayPaid("RECEIVED");
        manual.setPaymentMarkedBy(UUID.randomUUID());
        service.onGatewayEvent(manual.getId(), "pay_1", "REFUNDED", false);
        assertThat(manual.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(manual.getRefundReason()).isEqualTo(com.ospaulos.vupth.domain.payment.RefundReason.DOUBLE_PAYMENT);
    }

    @Test
    @DisplayName("estorno-asaas-casos (caso 3): Pix do Asaas pago DEPOIS do Recebi manual e estornado; aviso repetido de cobranca ja paga pelo Asaas nao estorna")
    void doublePaymentRefundsOnlyTheSecond() {
        var gateway = gatewayMock();
        Attendance manual = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        manual.setAsaasPaymentId("pay_2");
        manual.setAsaasStatus("DELETED");
        var paidFine = new com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent();
        paidFine.setChargedAttendanceId(manual.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(paidFine));

        assertThat(service.onGatewayEvent(manual.getId(), "pay_2", "RECEIVED", true)).isFalse();
        verify(gateway).refundCharge(manual);
        assertThat(manual.getRefundReason()).isEqualTo(com.ospaulos.vupth.domain.payment.RefundReason.DOUBLE_PAYMENT);
        assertThat(manual.getPaymentStatus()).as("pagamento duplo: o Recebi manual vale, segue PAID").isEqualTo(PaymentStatus.PAID);
        assertThat(paidFine.getChargedAttendanceId()).as("a multa paga na mao continua paga (DEC-498)").isEqualTo(manual.getId());

        Attendance viaAsaas = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        viaAsaas.setAsaasPaymentId("pay_3");
        viaAsaas.setAsaasStatus("PENDING");
        assertThat(service.onGatewayEvent(viaAsaas.getId(), "pay_3", "RECEIVED", true)).isTrue();
        assertThat(service.onGatewayEvent(viaAsaas.getId(), "pay_3", "CONFIRMED", true)).isFalse();
        verify(gateway, times(1)).refundCharge(any());
    }

    @Test
    @DisplayName("modal-com-gateway (DEC-337): com a cobranca do gateway, o cliente ve so o Pix dela; o profissional segue vendo o dele")
    void gatewayHidesProfessionalPixForClient() {
        withPixKey();
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setAsaasPaymentId("pay_1");
        a.setAsaasMode("SANDBOX");
        a.setAsaasStatus("PENDING");
        a.setAsaasPixPayload("000201ASAAS");

        PaymentResponse forClient = service.getPayment(a.getId(), clientId);
        assertThat(forClient.gateway()).isNotNull();
        assertThat(forClient.gateway().pixCopyPaste()).isEqualTo("000201ASAAS");
        assertThat(forClient.pixCopyPaste()).isNull();
        assertThat(forClient.pixKey()).isNull();
        assertThat(forClient.holderName()).isNull();
        assertThat(forClient.pixOwner()).isNull();

        PaymentResponse forPro = service.getPayment(a.getId(), professionalId);
        assertThat(forPro.pixCopyPaste()).contains("beto@mail.com");
        assertThat(forPro.pixOwner()).isEqualTo("PROFESSIONAL");

        a.setAsaasPixPayload(null); // cobranca sem o QR: o Pix do profissional volta, como na DEC-129
        assertThat(service.getPayment(a.getId(), clientId).pixCopyPaste()).contains("beto@mail.com");
    }

    @Test
    @DisplayName("GET sem chave: so o valor; cancelado pendente ou antigo da 409; inexistente 404")
    void getPaymentWithoutKey() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        PaymentResponse r = service.getPayment(a.getId(), clientId);
        assertThat(r.pixCopyPaste()).isNull();
        assertThat(r.holderName()).isNull();
        assertThat(r.keyType()).isNull();
        assertThat(r.pixOwner()).isNull();
        assertThat(r.amount()).isEqualByComparingTo("40");

        Attendance cancelled = attendance(AttendanceStatus.CANCELLED, PaymentStatus.PENDING);
        assertThatThrownBy(() -> service.getPayment(cancelled.getId(), clientId)).isInstanceOf(PaymentNotAvailableException.class);
        Attendance old = attendance(AttendanceStatus.FINISHED, null);
        assertThatThrownBy(() -> service.getPayment(old.getId(), clientId)).isInstanceOf(PaymentNotAvailableException.class);

        UUID missing = UUID.randomUUID();
        when(attendanceRepository.findById(missing)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getPayment(missing, clientId)).isInstanceOf(AttendanceNotFoundException.class);
    }

    @Test
    @DisplayName("Ja paguei: so o cliente, so de PENDING (na fila ou finalizado)")
    void claim() {
        Attendance a = attendance(AttendanceStatus.SCHEDULED, PaymentStatus.PENDING);

        assertThatThrownBy(() -> service.claim(a.getId(), professionalId)).isInstanceOf(PaymentAccessDeniedException.class);
        PaymentResponse r = service.claim(a.getId(), clientId);

        assertThat(r.status()).isEqualTo(PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(r.claimedAt()).isNotNull();
        verify(attendanceRepository).save(a);
        assertThatThrownBy(() -> service.claim(a.getId(), clientId)).isInstanceOf(PaymentInvalidStatusException.class);

        Attendance guest = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        guest.setClient(null);
        assertThatThrownBy(() -> service.claim(guest.getId(), clientId)).isInstanceOf(PaymentAccessDeniedException.class);
    }

    @Test
    @DisplayName("Recebi: profissional ou dono, de PENDING ou AWAITING; pago de novo da 409; outro da 403")
    void confirm() {
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(service.confirm(awaiting.getId(), ownerId).status()).isEqualTo(PaymentStatus.PAID);
        assertThat(awaiting.getPaymentConfirmedAt()).isNotNull();
        assertThatThrownBy(() -> service.confirm(awaiting.getId(), professionalId)).isInstanceOf(PaymentInvalidStatusException.class);

        Attendance pending = attendance(AttendanceStatus.IN_PROGRESS, PaymentStatus.PENDING);
        assertThat(service.confirm(pending.getId(), professionalId).status()).isEqualTo(PaymentStatus.PAID);
        assertThatThrownBy(() -> service.confirm(pending.getId(), clientId)).isInstanceOf(PaymentAccessDeniedException.class);

        Attendance noOwner = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        establishment.setOwner(null);
        assertThatThrownBy(() -> service.confirm(noOwner.getId(), ownerId)).isInstanceOf(PaymentAccessDeniedException.class);
        noOwner.setEstablishment(null);
        noOwner.setProfessional(null);
        assertThatThrownBy(() -> service.confirm(noOwner.getId(), ownerId)).isInstanceOf(PaymentAccessDeniedException.class);
    }

    @Test
    @DisplayName("Sim do modal: marca pago; ja pago ou sem pagamento nao e erro e nao marca; outro da 403")
    void confirmOnFinish() {
        Attendance pending = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.confirmOnFinish(pending.getId(), professionalId)).isTrue();
        assertThat(pending.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(service.confirmOnFinish(pending.getId(), professionalId)).isFalse();

        Attendance old = attendance(AttendanceStatus.FINISHED, null);
        assertThat(service.confirmOnFinish(old.getId(), professionalId)).isFalse();
        assertThatThrownBy(() -> service.confirmOnFinish(old.getId(), clientId)).isInstanceOf(PaymentAccessDeniedException.class);
    }

    // ─── as pendencias ───

    @Test
    @DisplayName("Pendencia do cliente e o portao: 409 PAYMENT_PENDING com os itens; sem pendencia passa")
    void clientPendingAndGate() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setPaymentNotReceivedAt(OffsetDateTime.now());
        // DEC-531: sem resposta do profissional, conta como recebido e nao e pendencia
        Attendance silent = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        when(attendanceRepository.findOpenPaymentsOfClient(clientId)).thenReturn(List.of(a, silent));
        when(attendanceRepository.findOpenPaymentsOfClient(strangerId)).thenReturn(List.of());

        PendingPaymentsResponse pending = service.pendingOfClient(clientId);
        assertThat(pending.count()).isEqualTo(1);
        assertThat(pending.total()).isEqualByComparingTo("40");
        assertThat(pending.items().get(0).professionalName()).isEqualTo("Beto");
        assertThat(pending.items().get(0).establishmentName()).isEqualTo("Loja");

        assertThatThrownBy(() -> service.assertNoPendingPayment(clientId))
                .isInstanceOfSatisfying(PaymentPendingException.class,
                        e -> assertThat(e.getPending().items()).hasSize(1));
        service.assertNoPendingPayment(strangerId);
    }

    @Test
    @DisplayName("DEC-83 (SPLIT_PIX): o cliente ve a multa e o total com ela; o profissional e o dono veem so o servico")
    void penaltyOnlyForClient() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "paymentMode",
                new com.ospaulos.vupth.infrastructure.config.PaymentMode("SPLIT_PIX"));
        withPixKey();
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        ClientPenaltyEvent fine = new ClientPenaltyEvent();
        fine.setAmount(new BigDecimal("5.00"));
        fine.setChargedAttendanceId(a.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(List.of(a.getId()))).thenReturn(List.of(fine));
        when(attendanceRepository.findOpenPaymentsOfProfessional(professionalId)).thenReturn(List.of(a));

        PaymentResponse forClient = service.getPayment(a.getId(), clientId);
        assertThat(forClient.penaltiesValue()).isEqualByComparingTo("5.00");
        assertThat(forClient.amount()).isEqualByComparingTo("45.00");

        // dois Pix (DEC-83): o do servico vai ao profissional, o da multa ao app; so o cliente recebe o da multa
        assertThat(forClient.pixCopyPaste()).isNotNull().contains("540540.00");
        assertThat(forClient.penaltyPixCopyPaste()).isNotNull().contains("54045.00");
        assertThat(forClient.penaltyHolderName()).isEqualTo("VUPTH");

        PaymentResponse forProfessional = service.getPayment(a.getId(), professionalId);
        assertThat(forProfessional.penaltyPixCopyPaste()).isNull();
        assertThat(forProfessional.penaltiesValue()).isEqualByComparingTo("0");
        assertThat(forProfessional.amount()).isEqualByComparingTo("40.00");
        assertThat(service.pendingOfProfessional(professionalId).items().get(0).amount()).isEqualByComparingTo("40.00");
    }

    @Test
    @DisplayName("DEC-85: o Recebi quita por qualquer forma (Pix, cartao, dinheiro ou nota) e guarda a forma; sem informar, fica nula")
    void confirmWithMethod() {
        Attendance card = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        PaymentResponse r = service.confirm(card.getId(), professionalId, com.ospaulos.vupth.domain.payment.PaymentMethod.CARTAO);
        assertThat(r.status()).isEqualTo(PaymentStatus.PAID);
        assertThat(r.paymentMethod()).isEqualTo(com.ospaulos.vupth.domain.payment.PaymentMethod.CARTAO);
        assertThat(card.getPaymentMethod()).isEqualTo(com.ospaulos.vupth.domain.payment.PaymentMethod.CARTAO);

        Attendance noMethod = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(service.confirm(noMethod.getId(), ownerId).paymentMethod()).isNull();
        assertThat(noMethod.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);

        Attendance onFinish = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.confirmOnFinish(onFinish.getId(), professionalId,
                com.ospaulos.vupth.domain.payment.PaymentMethod.NOTA)).isTrue();
        assertThat(onFinish.getPaymentMethod()).isEqualTo(com.ospaulos.vupth.domain.payment.PaymentMethod.NOTA);
        assertThat(onFinish.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    @DisplayName("DEC-93: ao confirmar o pagamento o corte e a multa que foi junto entram no livro do app; sem o livro nada quebra")
    void confirmRecordsLedger() {
        com.ospaulos.vupth.domain.payment.service.AppLedgerService ledger =
                mock(com.ospaulos.vupth.domain.payment.service.AppLedgerService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "appLedger", ledger);
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent penalty = mock(com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent.class);
        when(penalty.getAmount()).thenReturn(new BigDecimal("5.00"));
        when(penalty.getChargedAttendanceId()).thenReturn(a.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(penalty));

        service.confirm(a.getId(), professionalId);

        verify(ledger).record(eq(a), argThat(v -> v.compareTo(new BigDecimal("5.00")) == 0), eq(a.getPaymentConfirmedAt()));
    }

    @Test
    @DisplayName("DEC-85 (fase de testes, o padrao): o profissional ve o total como valor a receber, sem rotulo de multa; Pix total; sem Pix da multa")
    void testModeProfessionalSeesTotal() {
        withPixKey();
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        ClientPenaltyEvent fine = new ClientPenaltyEvent();
        fine.setAmount(new BigDecimal("5.00"));
        fine.setChargedAttendanceId(a.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(List.of(a.getId()))).thenReturn(List.of(fine));
        when(attendanceRepository.findOpenPaymentsOfProfessional(professionalId)).thenReturn(List.of(a));

        PaymentResponse forClient = service.getPayment(a.getId(), clientId);
        assertThat(forClient.penaltiesValue()).isEqualByComparingTo("5.00");
        assertThat(forClient.amount()).isEqualByComparingTo("45.00");
        assertThat(forClient.pixCopyPaste()).contains("540545.00");
        assertThat(forClient.penaltyPixCopyPaste()).isNull();

        PaymentResponse forProfessional = service.getPayment(a.getId(), professionalId);
        assertThat(forProfessional.penaltiesValue()).isEqualByComparingTo("0");
        assertThat(forProfessional.servicesValue()).isEqualByComparingTo("45.00");
        assertThat(forProfessional.amount()).isEqualByComparingTo("45.00");
        assertThat(service.pendingOfProfessional(professionalId).items().get(0).amount()).isEqualByComparingTo("45.00");
        assertThat(service.amountForProfessional(a.getId())).isEqualByComparingTo("45.00");
    }

    @Test
    @DisplayName("push-pagamento-pendente: o valor so existe com o pagamento PENDENTE (servicos mais multas)")
    void pendingAmount() {
        Attendance pending = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        Attendance paid = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        ClientPenaltyEvent fine = new ClientPenaltyEvent();
        fine.setAmount(new BigDecimal("5.00"));
        fine.setChargedAttendanceId(pending.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(List.of(pending.getId())))
                .thenReturn(List.of(fine));

        assertThat(service.pendingAmountOf(pending.getId())).isEqualByComparingTo("45.00");
        assertThat(service.pendingAmountOf(awaiting.getId())).isNull();
        assertThat(service.pendingAmountOf(paid.getId())).isNull();
    }

    @Test
    @DisplayName("push-pagamento-pendente: os lembretes trazem cliente, atendimento, loja e o valor com a multa")
    void reminders() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setPaymentNotReceivedAt(OffsetDateTime.now());
        Attendance silent = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING); // DEC-531: conta como recebido
        OffsetDateTime before = OffsetDateTime.now();
        when(attendanceRepository.findPendingPaymentsFinishedBefore(before)).thenReturn(List.of(a, silent));

        var reminders = service.remindersFinishedBefore(before);

        assertThat(reminders).hasSize(1);
        assertThat(reminders.get(0).clientId()).isEqualTo(clientId);
        assertThat(reminders.get(0).attendanceId()).isEqualTo(a.getId());
        assertThat(reminders.get(0).establishmentId()).isEqualTo(establishment.getId());
        assertThat(reminders.get(0).amount()).isEqualByComparingTo("40.00");
    }

    @Test
    @DisplayName("Dot do profissional: awaiting_count so dos AWAITING; itens com o nome (convidado tambem)")
    void professionalPending() {
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        Attendance guest = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        guest.setClient(null);
        guest.setGuestName("Visitante");
        when(attendanceRepository.findOpenPaymentsOfProfessional(professionalId)).thenReturn(List.of(awaiting, guest));

        ProfessionalPendingPaymentsResponse r = service.pendingOfProfessional(professionalId);

        assertThat(r.awaitingCount()).isEqualTo(1);
        assertThat(r.items()).extracting(ProfessionalPendingPaymentsResponse.Item::clientName)
                .containsExactly("Ana", "Visitante");

        when(attendanceRepository.findOpenPaymentsOfProfessional(strangerId)).thenReturn(List.of());
        assertThat(service.pendingOfProfessional(strangerId).items()).isEmpty();
    }

    // ─── testes-de-pagamento-massivos (DEC-92): todos os ramos do dinheiro ───

    private void chargePenalty(Attendance a, String amount) {
        ClientPenaltyEvent fine = new ClientPenaltyEvent();
        fine.setAmount(new BigDecimal(amount));
        fine.setChargedAttendanceId(a.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(fine));
    }

    @Test
    @DisplayName("SPLIT_PIX: sem o Pix do app, sem multa ou com o app sem chave, a multa nao gera o copia-e-cola dela")
    void splitWithoutPenaltyPix() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "paymentMode",
                new com.ospaulos.vupth.infrastructure.config.PaymentMode("SPLIT_PIX"));
        withPixKey();
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);

        // sem multa carregada
        assertThat(service.getPayment(a.getId(), clientId).penaltyPixCopyPaste()).isNull();

        chargePenalty(a, "5.00");
        // multa, mas o app nao tem Pix configurado no contexto (testes de unidade)
        org.springframework.test.util.ReflectionTestUtils.setField(service, "appPix", null);
        PaymentResponse noAppPix = service.getPayment(a.getId(), clientId);
        assertThat(noAppPix.penaltiesValue()).isEqualByComparingTo("5.00");
        assertThat(noAppPix.penaltyPixCopyPaste()).isNull();
        assertThat(noAppPix.penaltyHolderName()).isNull();

        // multa, app com Pix mas sem chave: o copia-e-cola e o titular saem nulos
        org.springframework.test.util.ReflectionTestUtils.setField(service, "appPix",
                new com.ospaulos.vupth.infrastructure.config.AppPix("", "VUPTH", "SAO PAULO"));
        PaymentResponse unconfigured = service.getPayment(a.getId(), clientId);
        assertThat(unconfigured.penaltyPixCopyPaste()).isNull();
        assertThat(unconfigured.penaltyHolderName()).isNull();
    }

    @Test
    @DisplayName("quem recebe o Pix: profissional sem chave e sem dono, dono sem chave, atendimento sem profissional ou sem loja")
    void pixKeyOwnerCorners() {
        BaseUser dona = establishment.getOwner().getBaseUser();
        dona.setPixKeyType(PixKeyType.EMAIL);
        dona.setPixKey("dona@mail.com");
        dona.setPixHolderName("Dona");

        // sem profissional na linha (removido): ninguem oferece a chave do dono (DEC-129/138), entao nao ha Pix, so o "ja paguei"
        Attendance noProfessional = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        noProfessional.setProfessional(null);
        PaymentResponse r = service.getPayment(noProfessional.getId(), clientId);
        assertThat(r.pixOwner()).isNull();
        assertThat(r.pixCopyPaste()).isNull();

        // com o profissional oferecendo, a chave do dono sai e nao e "PROFESSIONAL"
        professional.setOffersOwnerPix(true);
        Attendance offered = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        PaymentResponse viaOwner = service.getPayment(offered.getId(), clientId);
        assertThat(viaOwner.pixOwner()).isEqualTo("OWNER");
        assertThat(viaOwner.pixCopyPaste()).contains("dona@mail.com");
        professional.setOffersOwnerPix(false);

        // sem loja: sem dono, sem cidade e sem chave
        Attendance noEstablishment = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        noEstablishment.setEstablishment(null);
        PaymentResponse none = service.getPayment(noEstablishment.getId(), clientId);
        assertThat(none.pixCopyPaste()).isNull();
        assertThat(none.pixOwner()).isNull();

        // loja sem dono: sem chave
        establishment.setOwner(null);
        Attendance noOwner = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.getPayment(noOwner.getId(), clientId).pixCopyPaste()).isNull();

        // dono sem chave Pix: sem chave
        Owner ownerWithoutKey = new Owner(user("Dona sem chave"));
        establishment.setOwner(ownerWithoutKey);
        Attendance ownerNoKey = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.getPayment(ownerNoKey.getId(), clientId).pixCopyPaste()).isNull();
    }

    @Test
    @DisplayName("amountForProfessional: o servico no SPLIT_PIX e o total (servico + multa) na fase de testes")
    void amountForProfessionalByMode() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        chargePenalty(a, "5.00");

        assertThat(service.amountForProfessional(a.getId())).isEqualByComparingTo("45.00");

        org.springframework.test.util.ReflectionTestUtils.setField(service, "paymentMode",
                new com.ospaulos.vupth.infrastructure.config.PaymentMode("SPLIT_PIX"));
        assertThat(service.amountForProfessional(a.getId())).isEqualByComparingTo("40.00");
    }

    @Test
    @DisplayName("a chave do profissional vale mesmo com o atendimento sem loja: o Pix sai sem cidade")
    void keyWithoutEstablishmentHasNoCity() {
        withPixKey();
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setEstablishment(null);

        PaymentResponse r = service.getPayment(a.getId(), clientId);

        assertThat(r.pixOwner()).isEqualTo("PROFESSIONAL");
        assertThat(r.pixCopyPaste()).contains("beto@mail.com");
    }

    // ─── mutacao-pit-no-dinheiro (DEC-99): os mutantes que sobreviveram ───

    @Test
    @DisplayName("PIT: cancelado e ainda pendente nao tem pagamento: dizer que pagou e o Recebi dao 409 PaymentNotAvailable, nao seguem")
    void claimAndConfirmNeedAnAvailablePayment() {
        Attendance cancelled = attendance(AttendanceStatus.CANCELLED, PaymentStatus.PENDING);

        assertThatThrownBy(() -> service.claim(cancelled.getId(), clientId)).isInstanceOf(PaymentNotAvailableException.class);
        assertThatThrownBy(() -> service.confirm(cancelled.getId(), professionalId)).isInstanceOf(PaymentNotAvailableException.class);
        assertThat(cancelled.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("PIT: apagar a chave limpa a chave, o tipo e o titular; o titular de 25 letras vale e o de 26 nao")
    void deleteClearsEverythingAndHolderLimit() {
        when(userRepository.findById(professionalId)).thenReturn(Optional.of(professional.getBaseUser()));
        service.setPixKey(professionalId, new PixKeyRequest(PixKeyType.EMAIL, "b@m.com", "x".repeat(25)));
        assertThat(professional.getBaseUser().getPixHolderName()).hasSize(25);

        service.deletePixKey(professionalId);

        assertThat(professional.getBaseUser().getPixKey()).isNull();
        assertThat(professional.getBaseUser().getPixKeyType()).isNull();
        assertThat(professional.getBaseUser().getPixHolderName()).isNull();
    }

    @Test
    @DisplayName("PIT: a fila do profissional conta so os que dizem que pagaram; o status de um atendimento sai direto")
    void awaitingCountAndStatusOf() {
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        Attendance awaitingToo = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        Attendance pending = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        when(attendanceRepository.findOpenPaymentsOfProfessional(professionalId))
                .thenReturn(List.of(awaiting, awaitingToo, pending));

        assertThat(service.pendingOfProfessional(professionalId).awaitingCount()).isEqualTo(2);
        assertThat(service.statusOf(awaiting.getId())).isEqualTo(PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(service.statusOf(pending.getId())).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    @DisplayName("pagamento-manual-e-asaas: Nao recebi volta o 'Ja paguei' para PENDING; so profissional ou dono; so de AWAITING")
    void refuseClaim() {
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        awaiting.setPaymentClaimedAt(OffsetDateTime.now());
        assertThatThrownBy(() -> service.refuse(awaiting.getId(), clientId)).isInstanceOf(PaymentAccessDeniedException.class);
        assertThatThrownBy(() -> service.refuse(awaiting.getId(), strangerId)).isInstanceOf(PaymentAccessDeniedException.class);

        assertThat(service.refuse(awaiting.getId(), professionalId).status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(awaiting.getPaymentClaimedAt()).isNull();
        verify(attendanceRepository).save(awaiting);
        assertThatThrownBy(() -> service.refuse(awaiting.getId(), professionalId)).isInstanceOf(PaymentInvalidStatusException.class);

        Attendance byOwner = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(service.refuse(byOwner.getId(), ownerId).status()).isEqualTo(PaymentStatus.PENDING);

        Attendance paid = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        assertThatThrownBy(() -> service.refuse(paid.getId(), professionalId)).isInstanceOf(PaymentInvalidStatusException.class);
        Attendance cancelled = attendance(AttendanceStatus.CANCELLED, PaymentStatus.PENDING);
        assertThatThrownBy(() -> service.refuse(cancelled.getId(), professionalId)).isInstanceOf(PaymentNotAvailableException.class);
    }

    @Test
    @DisplayName("DEC-531: o nao recebi vale no concluido sem o Ja paguei; na fila, nao; o Recebi limpa")
    void notReceivedWithoutClaim() {
        Attendance finished = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.received(finished)).isTrue();
        assertThat(service.refuse(finished.getId(), professionalId).status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(finished.getPaymentNotReceivedAt()).isNotNull();
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.owedByClient(finished)).isTrue();
        assertThatThrownBy(() -> service.refuse(finished.getId(), professionalId)).isInstanceOf(PaymentInvalidStatusException.class);

        service.confirm(finished.getId(), professionalId);
        assertThat(finished.getPaymentNotReceivedAt()).isNull();
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.received(finished)).isTrue();

        Attendance inQueue = attendance(AttendanceStatus.SCHEDULED, PaymentStatus.PENDING);
        assertThatThrownBy(() -> service.refuse(inQueue.getId(), professionalId)).isInstanceOf(PaymentInvalidStatusException.class);
    }

    @Test
    @DisplayName("contestar-some-ao-fechar (DEC-304): refused_at diz ao cliente que houve recusa; some no Ja paguei, volta na nova recusa e some no Recebi")
    void refusedAtShown() {
        Attendance finished = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.getPayment(finished.getId(), clientId).refusedAt()).isNull();

        assertThat(service.refuse(finished.getId(), professionalId).refusedAt()).isNotNull();
        var shown = service.getPayment(finished.getId(), clientId);
        assertThat(shown.refusedAt()).isEqualTo(finished.getPaymentNotReceivedAt());
        assertThat(shown.claimedAt()).isNull();

        assertThat(service.claim(finished.getId(), clientId).refusedAt()).isNull();
        assertThat(service.refuse(finished.getId(), professionalId).refusedAt()).isNotNull();
        assertThat(service.confirm(finished.getId(), professionalId).refusedAt()).isNull();

        Attendance inQueue = attendance(AttendanceStatus.SCHEDULED, PaymentStatus.AWAITING_CONFIRMATION);
        assertThat(service.refuse(inQueue.getId(), professionalId).refusedAt()).as("na fila ainda nao se contesta").isNull();
    }

    @Test
    @DisplayName("DEC-531: o Nao do Finalizar guarda a resposta; ja pago nao muda; o cliente nao responde por ele")
    void notReceivedOnFinish() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThatThrownBy(() -> service.notReceivedOnFinish(a.getId(), clientId)).isInstanceOf(PaymentAccessDeniedException.class);
        service.notReceivedOnFinish(a.getId(), professionalId);
        assertThat(a.getPaymentNotReceivedAt()).isNotNull();

        Attendance paid = attendance(AttendanceStatus.FINISHED, PaymentStatus.PAID);
        service.notReceivedOnFinish(paid.getId(), professionalId);
        assertThat(paid.getPaymentNotReceivedAt()).isNull();
    }

    @Test
    @DisplayName("DEC-531: Pix do app em aberto nao e recebido; cobranca apagada conta como por fora; estornado nao e recebido nem devido")
    void receiptWithGateway() {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setAsaasPaymentId("pay_1");
        a.setAsaasStatus("PENDING");
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.owedByClient(a)).isTrue();
        a.setAsaasStatus("DELETED");
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.received(a)).isTrue();

        Attendance notCharged = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        notCharged.setPaymentViaApp(true);
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.owedByClient(notCharged)).as("o cliente ainda nao abriu o Pix do app").isTrue();

        Attendance refunded = attendance(AttendanceStatus.FINISHED, PaymentStatus.REFUNDED);
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.received(refunded)).isFalse();
        assertThat(com.ospaulos.vupth.domain.payment.PaymentReceipt.owedByClient(refunded)).isFalse();
    }

    @Test
    @DisplayName("pagamento-manual-e-asaas: o Recebi manual cancela a cobranca do Asaas (botao e Finalizar); sem cobranca nao chama o Asaas")
    void manualReceiptCancelsGatewayCharge() {
        com.ospaulos.vupth.domain.payment.service.PaymentGatewayService gateway =
                mock(com.ospaulos.vupth.domain.payment.service.PaymentGatewayService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "gateway", gateway);

        Attendance withCharge = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        withCharge.setAsaasPaymentId("pay_1");
        when(gateway.cancelCharge(withCharge)).thenReturn(true);
        assertThat(service.confirm(withCharge.getId(), professionalId).status()).isEqualTo(PaymentStatus.PAID);
        verify(gateway).cancelCharge(withCharge);
        verify(attendanceRepository, times(2)).save(withCharge); // quitou e gravou o cancelamento

        Attendance onFinish = attendance(AttendanceStatus.IN_PROGRESS, PaymentStatus.PENDING);
        onFinish.setAsaasPaymentId("pay_2");
        assertThat(service.confirmOnFinish(onFinish.getId(), professionalId)).isTrue();
        verify(gateway).cancelCharge(onFinish);

        Attendance noCharge = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        service.confirm(noCharge.getId(), professionalId);
        verify(gateway, never()).cancelCharge(noCharge);
    }

    @Test
    @DisplayName("pagamento-manual-e-asaas: o webhook do Asaas quita mesmo com o 'Ja paguei' esperando, e nao cancela nada")
    void webhookPaysWhileAwaiting() {
        com.ospaulos.vupth.domain.payment.service.PaymentGatewayService gateway =
                mock(com.ospaulos.vupth.domain.payment.service.PaymentGatewayService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "gateway", gateway);
        Attendance awaiting = attendance(AttendanceStatus.FINISHED, PaymentStatus.AWAITING_CONFIRMATION);
        awaiting.setAsaasPaymentId("pay_1");

        assertThat(service.onGatewayEvent(awaiting.getId(), "pay_1", "RECEIVED", true)).isTrue();
        assertThat(awaiting.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        verify(gateway, never()).cancelCharge(any());
        // depois de paga a mao, o aviso do Asaas nao quita de novo
        assertThat(service.onGatewayEvent(awaiting.getId(), "pay_1", "RECEIVED", true)).isFalse();
    }

    @Test
    @DisplayName("nao-chegou-tres-atrasos: quitar o corte que carregava a multa de atraso zera o contador; multa de outro tipo, nao")
    void paidLatePenaltyResetsTheLateCounter() {
        com.ospaulos.vupth.domain.client.service.LateArrivalService lateArrival =
                mock(com.ospaulos.vupth.domain.client.service.LateArrivalService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "lateArrival", lateArrival);

        Attendance withLate = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent late = mock(com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent.class);
        when(late.getType()).thenReturn(com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_ARRIVAL);
        when(late.getAmount()).thenReturn(new BigDecimal("5.00"));
        when(late.getChargedAttendanceId()).thenReturn(withLate.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(late));
        service.confirm(withLate.getId(), professionalId);
        verify(lateArrival).resetOnPenaltyPaid(client);

        org.mockito.Mockito.clearInvocations(lateArrival);
        Attendance withCancel = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent cancel = mock(com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent.class);
        when(cancel.getType()).thenReturn(com.ospaulos.vupth.domain.client.model.PenaltyType.LATE_CANCEL);
        when(cancel.getAmount()).thenReturn(new BigDecimal("5.00"));
        when(cancel.getChargedAttendanceId()).thenReturn(withCancel.getId());
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(List.of(cancel));
        service.confirm(withCancel.getId(), professionalId);
        verify(lateArrival, never()).resetOnPenaltyPaid(any());
    }

    @Test
    @DisplayName("DEC-406: o recebido padrao leva a multa so com a chave de taxa ligada, fora do SPLIT_PIX e do teste")
    void receivedDefaultWithPenalty() {
        var fees = mock(com.ospaulos.vupth.domain.feature.ProfessionalFeeService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "feeService", fees);
        when(fees.gatewayTable()).thenReturn(new com.ospaulos.vupth.domain.feature.ProfessionalFeeService.GatewayTable(
                new BigDecimal("1.99"), new BigDecimal("0.49"), new BigDecimal("0.0299")));
        ClientPenaltyEvent fine = new ClientPenaltyEvent(client, PenaltyType.LATE_ARRIVAL, null, 0, new BigDecimal("5.00"));
        when(penaltyRepository.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenAnswer(call -> {
            java.util.Collection<UUID> ids = call.getArgument(0);
            fine.setChargedAttendanceId(ids.iterator().next());
            return List.of(fine);
        });
        assertThat(receivedAfterConfirm(false, "30.00")).as("chave desligada").isNull();
        when(fees.active(professionalId)).thenReturn(true);
        assertThat(receivedAfterConfirm(false, "30.00")).isEqualByComparingTo("45.00");
        assertThat(receivedAfterConfirm(true, "30.00")).as("atendimento de teste").isNull();
        assertThat(receivedAfterConfirm(false, null)).as("servico legado").isNull();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "paymentMode",
                new com.ospaulos.vupth.infrastructure.config.PaymentMode("SPLIT_PIX"));
        assertThat(receivedAfterConfirm(false, "30.00")).as("SPLIT_PIX: a multa vai por outro Pix ao app").isNull();
    }

    private BigDecimal receivedAfterConfirm(boolean test, String proReceives) {
        Attendance a = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        a.setTest(test);
        org.springframework.test.util.ReflectionTestUtils.setField(a, "proReceives",
                proReceives == null ? null : new BigDecimal(proReceives));
        service.confirm(a.getId(), professionalId);
        return a.getReceivedAmount();
    }

    @Test
    @DisplayName("DEC-525: cliente sem app — o profissional e o dono veem o copia-e-cola e a chave por extenso; com app, a chave e so do cliente")
    void guestKeyForTheProfessional() {
        withPixKey();
        Attendance guest = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        guest.setClient(null);
        guest.setGuestName("Visitante");
        for (UUID viewer : List.of(professionalId, ownerId)) {
            var payment = service.getPayment(guest.getId(), viewer);
            assertThat(payment.pixKey()).isEqualTo("beto@mail.com");
            assertThat(payment.pixCopyPaste()).startsWith("000201").contains("beto@mail.com");
            assertThat(payment.holderName()).isEqualTo("Beto");
        }
        assertThatThrownBy(() -> service.getPayment(guest.getId(), strangerId)).isInstanceOf(PaymentAccessDeniedException.class);

        Attendance withApp = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        assertThat(service.getPayment(withApp.getId(), professionalId).pixKey()).isNull();
        assertThat(service.getPayment(withApp.getId(), clientId).pixKey()).isEqualTo("beto@mail.com");
    }

    @Test
    @DisplayName("DEC-525: cliente sem app e ninguem com chave Pix — sem QR e sem chave, so o valor")
    void guestWithoutKey() {
        Attendance guest = attendance(AttendanceStatus.FINISHED, PaymentStatus.PENDING);
        guest.setClient(null);
        var payment = service.getPayment(guest.getId(), professionalId);
        assertThat(payment.pixKey()).isNull();
        assertThat(payment.pixCopyPaste()).isNull();
        assertThat(payment.amount()).isEqualByComparingTo("40.00");
    }
}
