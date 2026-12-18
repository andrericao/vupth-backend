package com.ospaulos.vupth.web.rest.exception;

import io.sentry.Sentry;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Centralizes application exception handling.
 *
 * Every handled exception is logged with:
 *   [STATUS] ExceptionType | method=HTTP_METHOD path=REQUEST_URI | detail
 *
 * HTTP status convention:
 *   400 — Invalid data or business rule violation (invalid state)
 *   401 — Unauthenticated (wrong credentials, invalid/expired token)
 *   403 — Authenticated but not authorized for the resource
 *   404 — Resource not found
 *   409 — Conflict (duplicate, incompatible state)
 *   422 — Unprocessable entity (field validation failure)
 *   500 — Unexpected internal error
 *
 * Os erros de cada assunto ficam nas interfaces (modularizar-arquivos, DEC-376); aqui, so os gerais. E UM tratador so, de proposito:
 * com varios {@code @RestControllerAdvice}, o Spring olharia a causa do erro em um antes de olhar o proprio erro no outro, e a
 * resposta mudaria.
 *
 * @since v7
 * @compat ProfessionalAlreadyAffiliatedException added v14
 */
@RestControllerAdvice
public class GlobalExceptionHandler
        implements AttendanceErrors, EstablishmentErrors, PaymentErrors, AccountErrors, PlatformErrors {

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleEntityNotFound(
            EntityNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] EntityNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "NOT_FOUND");
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ErrorResponse> handleNoSuchElement(
            NoSuchElementException ex, HttpServletRequest req) {
        log.warn("[404] NoSuchElement | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, "Resource not found", "NOT_FOUND");
    }

    // Rota que nao existe. A partir do Spring 6.1 nenhum handler casa, o request cai no
    // servidor de arquivos estaticos e sai uma NoResourceFoundException; sem este handler ela
    // chegava no handleGeneric e virava 500 com stack trace. Dois estragos: o front nao
    // conseguia separar "rota nao existe" de "servidor quebrou", e o log de producao enchia de
    // ERROR com a MESMA assinatura de um 500 de verdade — foi o que escondeu, em 12/08, que
    // producao rodava uma build de seis semanas atras.
    // Log em warn e sem stack de proposito: o erro e do chamador, nao nosso.
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            NoResourceFoundException ex, HttpServletRequest req) {
        log.warn("[404] NoResourceFound | {} {} | rota inexistente", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.NOT_FOUND, "Resource not found", "NOT_FOUND");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.shared.PeriodTooLongException.class)
    public ResponseEntity<ErrorResponse> handlePeriodTooLong(
            com.ospaulos.vupth.domain.shared.PeriodTooLongException ex, HttpServletRequest req) {
        log.warn("[422] PeriodTooLong | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PERIOD_TOO_LONG");
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex, HttpServletRequest req) {
        log.warn("[400] MaxUploadSize | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        if (req.getRequestURI() != null && req.getRequestURI().endsWith("/not-received-contest")) {
            return build(HttpStatus.UNPROCESSABLE_ENTITY, "O anexo passa de 10 MB.", "PAYMENT_RECEIPT_INVALID");
        }
        return build(HttpStatus.BAD_REQUEST, "A foto passa de 2 MB.", "INVALID_PROFILE_PHOTO");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest req) {
        log.warn("[400] IllegalArgument | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_ARGUMENT");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] AccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, "Access denied", "ACCESS_DENIED");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ValidationErrorResponse> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest req) {
        Map<String, String> fieldErrors = new HashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(error.getField(), error.getDefaultMessage());
        }
        log.warn("[422] ValidationError | {} {} | fields={}", req.getMethod(), req.getRequestURI(), fieldErrors);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(new ValidationErrorResponse(
                        HttpStatus.UNPROCESSABLE_ENTITY.value(),
                        "Field validation error",
                        "VALIDATION_ERROR",
                        fieldErrors,
                        OffsetDateTime.now()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(
            HttpMessageNotReadableException ex, HttpServletRequest req) {
        log.warn("[400] HttpMessageNotReadable | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST,
                "Invalid data format in request body. Check field types and values.",
                "INVALID_REQUEST_BODY");
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex,
            HttpServletRequest req) {
        String detail = String.format("Invalid value for parameter '%s'", ex.getName());
        log.warn("[400] TypeMismatch | {} {} | {}", req.getMethod(), req.getRequestURI(), detail);
        return build(HttpStatus.BAD_REQUEST, detail, "INVALID_PATH_VARIABLE");
    }

    // 405 METHOD NOT ALLOWED — metodo HTTP errado para a rota (ex.: PATCH numa rota DELETE).
    // Sem este handler cairia no handleGeneric e viraria um 500 enganoso.
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        log.warn("[405] MethodNotSupported | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.METHOD_NOT_ALLOWED, ex.getMessage(), "METHOD_NOT_ALLOWED");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGeneric(Exception ex, HttpServletRequest req) {
        log.error("[500] UnexpectedError | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage(), ex);
        // BAK-2 sentry: o 500 tratado aqui nao chega ao SentryExceptionResolver; sem SENTRY_DSN e no-op.
        Sentry.captureException(ex);
        String debugMsg = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        return build(HttpStatus.INTERNAL_SERVER_ERROR, debugMsg, "INTERNAL_ERROR");
    }

    public record ValidationErrorResponse(
            int status,
            String message,
            String code,
            Map<String, String> fieldErrors,
            OffsetDateTime timestamp) {
    }
}
