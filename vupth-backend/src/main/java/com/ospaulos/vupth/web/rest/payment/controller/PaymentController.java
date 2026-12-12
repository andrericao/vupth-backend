package com.ospaulos.vupth.web.rest.payment.controller;

import com.ospaulos.vupth.api.payment.dto.request.PixKeyRequest;
import com.ospaulos.vupth.api.payment.dto.response.PaymentResponse;
import com.ospaulos.vupth.api.payment.dto.response.PendingPaymentsResponse;
import com.ospaulos.vupth.api.payment.dto.response.PixKeyResponse;
import com.ospaulos.vupth.api.payment.dto.response.ProfessionalPendingPaymentsResponse;
import com.ospaulos.vupth.domain.payment.service.PaymentNotifier;
import com.ospaulos.vupth.domain.payment.service.PaymentService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * Pagamento por Pix, sem gateway (pagamento-pix, contrato 2a2b0ec + adendos de 10/10). JSON em
 * snake_case. Os avisos saem depois do commit, pelo {@link PaymentNotifier}.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;
    private final PaymentNotifier paymentNotifier;

    @PutMapping("/professional/me/pix")
    public ResponseEntity<PixKeyResponse> setPixKey(@RequestBody @Valid PixKeyRequest request,
                                                    @AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(paymentService.setPixKey(principal.getUserId(), request));
    }

    @GetMapping("/professional/me/pix")
    public ResponseEntity<PixKeyResponse> getPixKey(@AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(paymentService.getPixKey(principal.getUserId()));
    }

    /** pix-so-confirma (DEC-129/138): o profissional escolhe oferecer a chave Pix do dono; padrao desligado. */
    @GetMapping("/professional/me/owner-pix-offer")
    public ResponseEntity<java.util.Map<String, Boolean>> ownerPixOffer(@AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(java.util.Map.of("offers_owner_pix", paymentService.ownerPixOffered(principal.getUserId())));
    }

    @PutMapping("/professional/me/owner-pix-offer")
    public ResponseEntity<java.util.Map<String, Boolean>> setOwnerPixOffer(
            @RequestBody java.util.Map<String, Boolean> body, @AuthenticationPrincipal UserDetailsImpl principal) {
        Boolean value = body == null ? null : body.get("offers_owner_pix");
        if (value == null) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(java.util.Map.of("offers_owner_pix", paymentService.setOwnerPixOffered(principal.getUserId(), value)));
    }

    @DeleteMapping("/professional/me/pix")
    public ResponseEntity<Void> deletePixKey(@AuthenticationPrincipal UserDetailsImpl principal) {
        paymentService.deletePixKey(principal.getUserId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/attendances/{attendanceId}/payment")
    public ResponseEntity<PaymentResponse> getPayment(@PathVariable UUID attendanceId,
                                                      @AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(paymentService.getPayment(attendanceId, principal.getUserId()));
    }

    /** "Ja paguei" (cliente). Avisa o profissional: push e WS PAYMENT_CLAIMED (o dot). */
    @PostMapping("/attendances/{attendanceId}/payment/claim")
    public ResponseEntity<PaymentResponse> claim(@PathVariable UUID attendanceId,
                                                 @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("PAYMENT CONTROLLER CLAIM {} by client={}", attendanceId, principal.getUserId());
        PaymentResponse response = paymentService.claim(attendanceId, principal.getUserId());
        paymentNotifier.claimed(attendanceId, paymentService.amountForProfessional(attendanceId)); // o que cai no Pix do profissional (DEC-83/85)
        return ResponseEntity.ok(response);
    }

    /** "Recebi" (profissional ou dono). Avisa o cliente: push e WS PAYMENT_CONFIRMED. */
    @PostMapping("/attendances/{attendanceId}/payment/confirm")
    public ResponseEntity<PaymentResponse> confirm(@PathVariable UUID attendanceId,
                                                   @RequestBody(required = false)
                                                   com.ospaulos.vupth.api.payment.dto.request.ConfirmPaymentRequest body,
                                                   @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("PAYMENT CONTROLLER CONFIRM {} by={}", attendanceId, principal.getUserId());
        PaymentResponse response = paymentService.confirm(attendanceId, principal.getUserId(),
                body == null ? null : body.method(), body == null ? null : body.receivedAmount());
        paymentNotifier.confirmed(attendanceId);
        return ResponseEntity.ok(response);
    }

    /** "Nao recebi" (profissional ou dono): recusa o "Ja paguei"; o atendimento segue pendente e o cliente e avisado (PAYMENT_REFUSED). */
    @PostMapping("/attendances/{attendanceId}/payment/refuse")
    public ResponseEntity<PaymentResponse> refuse(@PathVariable UUID attendanceId,
                                                  @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("PAYMENT CONTROLLER REFUSE {} by={}", attendanceId, principal.getUserId());
        PaymentResponse response = paymentService.refuse(attendanceId, principal.getUserId());
        paymentNotifier.refused(attendanceId);
        return ResponseEntity.ok(response);
    }

    /** pagamento-declarado-contestavel (F4): o cliente confirma o "Recebi" do profissional. Idempotente. */
    @PostMapping("/attendances/{attendanceId}/payment/acknowledge")
    public ResponseEntity<PaymentResponse> acknowledge(@PathVariable UUID attendanceId,
                                                       @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("PAYMENT CONTROLLER ACKNOWLEDGE {} by client={}", attendanceId, principal.getUserId());
        return ResponseEntity.ok(paymentService.acknowledge(attendanceId, principal.getUserId()));
    }

    /** pagamento-declarado-contestavel (F4): o cliente contesta o "Recebi"; abre pendencia visivel ao ADMIN e ao relatorio. */
    @PostMapping("/attendances/{attendanceId}/payment/contest")
    public ResponseEntity<PaymentResponse> contest(@PathVariable UUID attendanceId,
                                                   @RequestBody(required = false)
                                                   @jakarta.validation.Valid com.ospaulos.vupth.api.payment.dto.request.ContestPaymentRequest body,
                                                   @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("PAYMENT CONTROLLER CONTEST {} by client={}", attendanceId, principal.getUserId());
        return ResponseEntity.ok(paymentService.contest(attendanceId, principal.getUserId(), body == null ? null : body.reason()));
    }

    /**
     * contestar-nao-recebi (DEC-304): formulario do cliente ({@code reason} e {@code file} opcionais, multipart ate 3 MB). Vai por
     * e-mail ao VUPTH e o cliente deixa de ser bloqueado por este atendimento. 409 se nao esta pendente ou ja foi contestado.
     */
    @PostMapping(value = "/attendances/{attendanceId}/payment/not-received-contest", consumes = "multipart/form-data")
    public ResponseEntity<PaymentResponse> contestNotReceived(
            @PathVariable UUID attendanceId,
            @RequestParam(required = false) String reason,
            @RequestParam(required = false) org.springframework.web.multipart.MultipartFile file,
            @AuthenticationPrincipal UserDetailsImpl principal) throws java.io.IOException {
        log.info("PAYMENT CONTROLLER NOT-RECEIVED-CONTEST {} by client={}", attendanceId, principal.getUserId());
        return ResponseEntity.ok(paymentService.contestNotReceived(attendanceId, principal.getUserId(), reason,
                file == null ? null : file.getBytes(), file == null ? null : file.getOriginalFilename(),
                file == null ? null : file.getContentType()));
    }

    @GetMapping("/clients/me/pending-payments")
    public ResponseEntity<PendingPaymentsResponse> pendingOfClient(@AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(paymentService.pendingOfClient(principal.getUserId()));
    }

    @GetMapping("/professional/me/pending-payments")
    public ResponseEntity<ProfessionalPendingPaymentsResponse> pendingOfProfessional(
            @AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(paymentService.pendingOfProfessional(principal.getUserId()));
    }
}
