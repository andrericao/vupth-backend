package com.ospaulos.vupth.web.rest.exception;

import com.ospaulos.vupth.domain.serviceItem.exception.InvalidPriceSplitException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.time.OffsetDateTime;

/** Pagamento, Pix, Asaas, multas, campanha e indicacao. Parte do {@link GlobalExceptionHandler} (modularizar-arquivos, DEC-376). */
public interface PaymentErrors extends ErrorHandling {

    @ExceptionHandler(com.ospaulos.vupth.domain.serviceItem.exception.ServiceProcessingException.class)
    default ResponseEntity<ErrorResponse> handleServiceProcessing(
            com.ospaulos.vupth.domain.serviceItem.exception.ServiceProcessingException ex, HttpServletRequest req) {
        log.warn("[{}] {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(InvalidPriceSplitException.class)
    default ResponseEntity<ErrorResponse> handleInvalidPriceSplit(
            InvalidPriceSplitException ex, HttpServletRequest req) {
        log.warn("[422] InvalidPriceSplit | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SERVICE_PRICE_SPLIT_INVALID");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException.class)
    default ResponseEntity<ErrorResponse> handleInvalidReceipt(
            com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException ex, HttpServletRequest req) {
        log.warn("[422] InvalidReceipt | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PAYMENT_RECEIPT_INVALID");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.client.exception.PenaltyLimitException.class)
    default ResponseEntity<PenaltyLimitErrorResponse> handlePenaltyLimit(
            com.ospaulos.vupth.domain.client.exception.PenaltyLimitException ex, HttpServletRequest req) {
        log.warn("[409] PenaltyLimit | {} {} | multas={}", req.getMethod(), req.getRequestURI(), ex.getPenalties().size());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new PenaltyLimitErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "PENALTY_LIMIT_REACHED", OffsetDateTime.now(),
                ex.getLimit(), ex.getTotal(), ex.getPenalties(), ex.getPaymentId()));
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.client.exception.PenaltyPaymentException.class)
    default ResponseEntity<ErrorResponse> handlePenaltyPayment(
            com.ospaulos.vupth.domain.client.exception.PenaltyPaymentException ex, HttpServletRequest req) {
        log.warn("[{}] PenaltyPayment {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.infrastructure.asaas.AsaasException.class)
    default ResponseEntity<ErrorResponse> handleAsaas(
            com.ospaulos.vupth.infrastructure.asaas.AsaasException ex, HttpServletRequest req) {
        log.warn("[{}] Asaas {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    // DEC-273: profissional sem CPF depois do prazo do Asaas nao recebe cliente; o cliente escolhe outro.
    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalUnavailable(
            com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, "This professional is not available right now.", "PROFESSIONAL_UNAVAILABLE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentPendingException.class)
    default ResponseEntity<PaymentPendingErrorResponse> handlePaymentPending(
            com.ospaulos.vupth.domain.payment.exception.PaymentPendingException ex, HttpServletRequest req) {
        log.warn("[409] PaymentPending | {} {} | pendencias={}", req.getMethod(), req.getRequestURI(),
                ex.getPending().count());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new PaymentPendingErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "PAYMENT_PENDING",
                ex.getPending().count(), ex.getPending().total(), ex.getPending().items(), OffsetDateTime.now()));
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentNotAvailableException.class)
    default ResponseEntity<ErrorResponse> handlePaymentNotAvailable(
            com.ospaulos.vupth.domain.payment.exception.PaymentNotAvailableException ex, HttpServletRequest req) {
        log.warn("[409] PaymentNotAvailable | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PAYMENT_NOT_AVAILABLE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentInvalidStatusException.class)
    default ResponseEntity<ErrorResponse> handlePaymentInvalidStatus(
            com.ospaulos.vupth.domain.payment.exception.PaymentInvalidStatusException ex, HttpServletRequest req) {
        log.warn("[409] PaymentInvalidStatus | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PAYMENT_INVALID_STATUS");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentAccessDeniedException.class)
    default ResponseEntity<ErrorResponse> handlePaymentAccessDenied(
            com.ospaulos.vupth.domain.payment.exception.PaymentAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] PaymentAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "PAYMENT_ACCESS_DENIED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.campaign.exception.CampaignException.class)
    default ResponseEntity<ErrorResponse> handleCampaign(
            com.ospaulos.vupth.domain.campaign.exception.CampaignException ex, HttpServletRequest req) {
        log.warn("[{}] Campaign {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.referral.exception.ReferralException.class)
    default ResponseEntity<ErrorResponse> handleReferral(
            com.ospaulos.vupth.domain.referral.exception.ReferralException ex, HttpServletRequest req) {
        log.warn("[{}] Referral {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException.class)
    default ResponseEntity<ErrorResponse> handlePixKeyNotSet(
            com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException ex, HttpServletRequest req) {
        log.warn("[404] PixKeyNotSet | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "PIX_KEY_NOT_SET");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException.class)
    default ResponseEntity<ErrorResponse> handleAccountIncomplete(
            com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException ex, HttpServletRequest req) {
        log.warn("[422] AccountIncomplete | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ACCOUNT_INCOMPLETE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PixKeyInvalidException.class)
    default ResponseEntity<ErrorResponse> handlePixKeyInvalid(
            com.ospaulos.vupth.domain.payment.exception.PixKeyInvalidException ex, HttpServletRequest req) {
        log.warn("[422] PixKeyInvalid | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PIX_KEY_INVALID");
    }

    /** 409 do limite de multas: o limite, o total, cada multa e o pagamento avulso vigente (para reabrir o Pix). */
    record PenaltyLimitErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            int limit,
            java.math.BigDecimal total,
            java.util.List<com.ospaulos.vupth.api.client.dto.response.PenaltyChargeResponse> penalties,
            @com.fasterxml.jackson.annotation.JsonProperty("payment_id") java.util.UUID paymentId) {
    }

    /** 409 PAYMENT_PENDING: a pendencia vem junto, para o app mostrar o que falta pagar (pagamento-pix). */
    record PaymentPendingErrorResponse(
            int status,
            String message,
            String code,
            int count,
            java.math.BigDecimal total,
            java.util.List<com.ospaulos.vupth.api.payment.dto.response.PendingPaymentsResponse.Item> items,
            OffsetDateTime timestamp) {
    }
}
