package com.ospaulos.vupth.web.rest.exception;

import com.ospaulos.vupth.api.user.policy.PasswordPolicy;
import com.ospaulos.vupth.domain.address.exception.InvalidCoordinatesException;
import com.ospaulos.vupth.domain.address.exception.InvalidUfException;
import com.ospaulos.vupth.domain.address.exception.ReverseGeocodeNotFoundException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationAccessDeniedException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationAlreadyPendingException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyCancelledException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyRatedException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceCancelNotAllowedException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNoRoomForServiceException;
import com.ospaulos.vupth.domain.attendance.exception.ClientAlreadyInQueueException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyInProgressException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceInvalidStatusException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceServiceItemNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.ServiceItemNotOfProfessionalException;
import com.ospaulos.vupth.domain.attendance.exception.TargetTimeNotFeasibleException;
import com.ospaulos.vupth.domain.attendance.exception.ExitPenaltyNotAcknowledgedException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionOutsideBusinessHoursException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionHorizonExceededException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionBeforeQueueEndException;
import com.ospaulos.vupth.domain.attendance.exception.ProfessionalAgendaFullException;
import com.ospaulos.vupth.domain.client.exception.ClientNotFoundException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotAllowedException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotFoundException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapAlreadyPendingException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapNotAllowedException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapRequestNotFoundException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentHasActiveAttendancesException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotOpenException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentHoursRequiredException;
import com.ospaulos.vupth.domain.establishment.exception.InvalidBusinessHoursException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionOutsideProfessionalHoursException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHoursOutsideEstablishmentException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotReadyException;
import com.ospaulos.vupth.domain.establishment.exception.InvalidShowcaseFilterException;
import com.ospaulos.vupth.domain.interval.exception.IntervalConflictException;
import com.ospaulos.vupth.domain.interval.exception.IntervalNotFoundException;
import com.ospaulos.vupth.domain.interval.exception.InvalidIntervalTimeException;
import com.ospaulos.vupth.domain.owner.exception.OwnerNotFoundException;
import com.ospaulos.vupth.domain.professional.exception.NotAProfessionalException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalAlreadyAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHasActiveAttendancesException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHasNoServiceException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAcceptingNewException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.queue.exception.ClientNotInQueueException;
import com.ospaulos.vupth.domain.refreshToken.exception.RefreshTokenInvalidException;
import com.ospaulos.vupth.domain.refreshToken.exception.RefreshTokenNotFound;
import com.ospaulos.vupth.domain.serviceItem.exception.InvalidPriceSplitException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemAlreadyExistsException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceTypeKeywordAlreadyExistsException;
import com.ospaulos.vupth.api.professional.exception.UserAlreadyProfessionalException;
import com.ospaulos.vupth.api.user.exception.AccountDeleteNotAllowedException;
import com.ospaulos.vupth.api.user.exception.AccountDeactivateNotAllowedException;
import com.ospaulos.vupth.api.user.exception.AccountDeactivatedException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException;
import com.ospaulos.vupth.api.user.exception.AccountDeletionLinkInvalidException;
import com.ospaulos.vupth.api.user.exception.EmailNotAvailableException;
import com.ospaulos.vupth.api.user.exception.InvalidBirthDateException;
import com.ospaulos.vupth.api.user.exception.InvalidCurrentPasswordException;
import com.ospaulos.vupth.api.user.exception.InvalidResetCodeException;
import com.ospaulos.vupth.api.user.exception.ResetCodeExpiredException;
import com.ospaulos.vupth.api.user.exception.EmailsAreTheSameException;
import com.ospaulos.vupth.api.user.exception.UserNotFoundException;
import com.ospaulos.vupth.api.user.exception.NoFieldsToUpdateException;
import io.sentry.Sentry;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import com.ospaulos.vupth.domain.user.exception.EmailNotRegisteredException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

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
 * @since v7
 * @compat ProfessionalAlreadyAffiliatedException added v14
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // ─────────────────────────────────────────────
    // 404 NOT FOUND
    // ─────────────────────────────────────────────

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

    @ExceptionHandler(AttendanceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAttendanceNotFound(
            AttendanceNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AttendanceNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ATTENDANCE_NOT_FOUND");
    }

    @ExceptionHandler(EstablishmentNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentNotFound(
            EstablishmentNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] EstablishmentNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ESTABLISHMENT_NOT_FOUND");
    }

    @ExceptionHandler(ReverseGeocodeNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleReverseGeocodeNotFound(
            ReverseGeocodeNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ReverseGeocodeNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "GEOCODING_ADDRESS_NOT_FOUND");
    }

    @ExceptionHandler(InvalidPriceSplitException.class)
    public ResponseEntity<ErrorResponse> handleInvalidPriceSplit(
            InvalidPriceSplitException ex, HttpServletRequest req) {
        log.warn("[422] InvalidPriceSplit | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SERVICE_PRICE_SPLIT_INVALID");
    }

    @ExceptionHandler(InvalidCoordinatesException.class)
    public ResponseEntity<ErrorResponse> handleInvalidCoordinates(
            InvalidCoordinatesException ex, HttpServletRequest req) {
        log.warn("[422] InvalidCoordinates | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ADDRESS_INVALID_COORDINATES");
    }

    @ExceptionHandler(InvalidShowcaseFilterException.class)
    public ResponseEntity<ErrorResponse> handleInvalidShowcaseFilter(
            InvalidShowcaseFilterException ex, HttpServletRequest req) {
        log.warn("[422] InvalidShowcaseFilter | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_INVALID_FILTER");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.shared.PeriodTooLongException.class)
    public ResponseEntity<ErrorResponse> handlePeriodTooLong(
            com.ospaulos.vupth.domain.shared.PeriodTooLongException ex, HttpServletRequest req) {
        log.warn("[422] PeriodTooLong | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PERIOD_TOO_LONG");
    }

    @ExceptionHandler(InvalidUfException.class)
    public ResponseEntity<ErrorResponse> handleInvalidUf(
            InvalidUfException ex, HttpServletRequest req) {
        log.warn("[422] InvalidUf | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ADDRESS_INVALID_UF");
    }

    @ExceptionHandler(EstablishmentNotReadyException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentNotReady(
            EstablishmentNotReadyException ex, HttpServletRequest req) {
        log.warn("[422] EstablishmentNotReady | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_NOT_READY");
    }

    @ExceptionHandler(InvalidBusinessHoursException.class)
    public ResponseEntity<ErrorResponse> handleInvalidBusinessHours(
            InvalidBusinessHoursException ex, HttpServletRequest req) {
        log.warn("[422] InvalidBusinessHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BUSINESS_HOURS_INVALID");
    }

    @ExceptionHandler(EstablishmentHoursRequiredException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentHoursRequired(
            EstablishmentHoursRequiredException ex, HttpServletRequest req) {
        log.warn("[422] EstablishmentHoursRequired | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_HOURS_REQUIRED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.user.exception.InvalidProfilePhotoException.class)
    public ResponseEntity<ErrorResponse> handleInvalidProfilePhoto(
            com.ospaulos.vupth.domain.user.exception.InvalidProfilePhotoException ex, HttpServletRequest req) {
        log.warn("[400] InvalidProfilePhoto | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_PROFILE_PHOTO");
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

    @ExceptionHandler(com.ospaulos.vupth.domain.shared.storage.StorageNotConfiguredException.class)
    public ResponseEntity<ErrorResponse> handleStorageNotConfigured(
            com.ospaulos.vupth.domain.shared.storage.StorageNotConfiguredException ex, HttpServletRequest req) {
        log.error("[503] StorageNotConfigured | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), "STORAGE_NOT_CONFIGURED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.ProfessionalAgendaOnlyException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalAgendaOnly(
            com.ospaulos.vupth.domain.professional.exception.ProfessionalAgendaOnlyException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAgendaOnly | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_AGENDA_ONLY");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.OperationModeLockedException.class)
    public ResponseEntity<ErrorResponse> handleOperationModeLocked(
            com.ospaulos.vupth.domain.professional.exception.OperationModeLockedException ex, HttpServletRequest req) {
        log.warn("[409] OperationModeLocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OPERATION_MODE_LOCKED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.NoShowException.class)
    public ResponseEntity<NoShowErrorResponse> handleNoShow(
            com.ospaulos.vupth.domain.attendance.exception.NoShowException ex, HttpServletRequest req) {
        log.warn("[409] NoShow {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new NoShowErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), ex.getCode(), OffsetDateTime.now(), ex.getAvailableAt(),
                ex.getAvailableAt() == null ? null
                        : Math.max(0, java.time.Duration.between(OffsetDateTime.now(), ex.getAvailableAt()).getSeconds())));
    }

    /** 409 da falta: com {@code available_at} (a hora a partir da qual o botao vale), quando for cedo. */
    public record NoShowErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("available_at") OffsetDateTime availableAt,
            @com.fasterxml.jackson.annotation.JsonProperty("seconds_left") Long secondsLeft) {
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.NoShowRemovedException.class)
    public ResponseEntity<ErrorResponse> handleNoShowRemoved(
            com.ospaulos.vupth.domain.attendance.exception.NoShowRemovedException ex, HttpServletRequest req) {
        log.warn("[410] NoShowRemoved | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.GONE, ex.getMessage(), "NO_SHOW_REMOVED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.EstablishmentNobodyWorkingException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentNobodyWorking(
            com.ospaulos.vupth.domain.establishment.exception.EstablishmentNobodyWorkingException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentNobodyWorking | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_NOBODY_WORKING");
    }

    @ExceptionHandler(ExitPenaltyNotAcknowledgedException.class)
    public ResponseEntity<ExitPenaltyErrorResponse> handleExitPenaltyNotAcknowledged(
            ExitPenaltyNotAcknowledgedException ex, HttpServletRequest req) {
        log.warn("[409] ExitPenaltyNotAcknowledged | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ExitPenaltyErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "EXIT_PENALTY_NOT_ACKNOWLEDGED",
                ex.getExitPenaltyValue(), OffsetDateTime.now()));
    }

    @ExceptionHandler(TargetTimeNotFeasibleException.class)
    public ResponseEntity<ErrorResponse> handleTargetTimeNotFeasible(
            TargetTimeNotFeasibleException ex, HttpServletRequest req) {
        log.warn("[422] TargetTimeNotFeasible | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_TARGET_NOT_FEASIBLE");
    }

    @ExceptionHandler(IntentionOutsideProfessionalHoursException.class)
    public ResponseEntity<ErrorResponse> handleIntentionOutsideProfessionalHours(
            IntentionOutsideProfessionalHoursException ex, HttpServletRequest req) {
        log.warn("[422] IntentionOutsideProfessionalHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_OUTSIDE_PROFESSIONAL_HOURS");
    }

    @ExceptionHandler(ProfessionalHoursOutsideEstablishmentException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalHoursOutsideEstablishment(
            ProfessionalHoursOutsideEstablishmentException ex, HttpServletRequest req) {
        log.warn("[422] ProfessionalHoursOutsideEstablishment | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PROFESSIONAL_HOURS_OUTSIDE_ESTABLISHMENT");
    }

    @ExceptionHandler(IntentionOutsideBusinessHoursException.class)
    public ResponseEntity<ErrorResponse> handleIntentionOutsideBusinessHours(
            IntentionOutsideBusinessHoursException ex, HttpServletRequest req) {
        log.warn("[422] IntentionOutsideBusinessHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_OUTSIDE_BUSINESS_HOURS");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaSlotTakenException.class)
    public ResponseEntity<ErrorResponse> handleAgendaSlotTaken(
            com.ospaulos.vupth.domain.attendance.exception.AgendaSlotTakenException ex, HttpServletRequest req) {
        log.warn("[409] AgendaSlotTaken | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_SLOT_TAKEN");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingClientNameRequiredException.class)
    public ResponseEntity<ErrorResponse> handleBookingClientNameRequired(
            com.ospaulos.vupth.domain.attendance.exception.BookingClientNameRequiredException ex, HttpServletRequest req) {
        log.warn("[422] BookingClientNameRequired | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BOOKING_CLIENT_NAME_REQUIRED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingClientNotKnownException.class)
    public ResponseEntity<ErrorResponse> handleBookingClientNotKnown(
            com.ospaulos.vupth.domain.attendance.exception.BookingClientNotKnownException ex, HttpServletRequest req) {
        log.warn("[422] BookingClientNotKnown | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BOOKING_CLIENT_NOT_KNOWN");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingNotCancellableException.class)
    public ResponseEntity<ErrorResponse> handleBookingNotCancellable(
            com.ospaulos.vupth.domain.attendance.exception.BookingNotCancellableException ex, HttpServletRequest req) {
        log.warn("[409] BookingNotCancellable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "BOOKING_NOT_CANCELLABLE");
    }

    /** agenda-pelo-profissional (DEC-299): o aviso do conflito com a lista; o app pergunta e reenvia com confirm_conflict. */
    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException.class)
    public ResponseEntity<AgendaConflictResponse> handleAgendaConflict(
            com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException ex, HttpServletRequest req) {
        log.warn("[409] AgendaConflict | {} {}", req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new AgendaConflictResponse(HttpStatus.CONFLICT.value(),
                ex.getMessage(), "AGENDA_CONFLICT", OffsetDateTime.now(), ex.getConflicts()));
    }

    public record AgendaConflictResponse(int status, String message, String code, OffsetDateTime timestamp,
            java.util.List<com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException.Conflict> conflicts) {
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException.class)
    public ResponseEntity<ErrorResponse> handleInvalidReceipt(
            com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException ex, HttpServletRequest req) {
        log.warn("[422] InvalidReceipt | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PAYMENT_RECEIPT_INVALID");
    }

    @ExceptionHandler(IntentionHorizonExceededException.class)
    public ResponseEntity<ErrorResponse> handleIntentionHorizonExceeded(
            IntentionHorizonExceededException ex, HttpServletRequest req) {
        log.warn("[422] IntentionHorizonExceeded | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_HORIZON_EXCEEDED");
    }

    @ExceptionHandler(IntentionBeforeQueueEndException.class)
    public ResponseEntity<ErrorResponse> handleIntentionBeforeQueueEnd(
            IntentionBeforeQueueEndException ex, HttpServletRequest req) {
        log.warn("[422] IntentionBeforeQueueEnd | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_BEFORE_QUEUE_END");
    }

    @ExceptionHandler(ProfessionalAgendaFullException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalAgendaFull(
            ProfessionalAgendaFullException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAgendaFull | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_AGENDA_FULL");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.startcode.StartCodeException.class)
    public ResponseEntity<ErrorResponse> handleStartCode(
            com.ospaulos.vupth.domain.attendance.startcode.StartCodeException ex, HttpServletRequest req) {
        log.warn("[422] StartCode {} | {} {}", ex.code(), req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), ex.code());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.CutRequestNotPendingException.class)
    public ResponseEntity<ErrorResponse> handleCutRequestNotPending(
            com.ospaulos.vupth.domain.attendance.exception.CutRequestNotPendingException ex, HttpServletRequest req) {
        log.warn("[409] CutRequestNotPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CUT_REQUEST_NOT_PENDING");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException.class)
    public ResponseEntity<ErrorResponse> handleAgendaSlotRequested(
            com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException ex, HttpServletRequest req) {
        log.warn("[409] AgendaSlotRequested | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_SLOT_REQUESTED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.CutRequestExpiredException.class)
    public ResponseEntity<ErrorResponse> handleCutRequestExpired(
            com.ospaulos.vupth.domain.attendance.exception.CutRequestExpiredException ex, HttpServletRequest req) {
        log.warn("[409] CutRequestExpired | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CUT_REQUEST_EXPIRED");
    }

    @ExceptionHandler(ServiceItemNotOfProfessionalException.class)
    public ResponseEntity<ErrorResponse> handleServiceItemNotOfProfessional(
            ServiceItemNotOfProfessionalException ex, HttpServletRequest req) {
        log.warn("[422] ServiceItemNotOfProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SERVICE_ITEM_NOT_OF_PROFESSIONAL");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.SelfBookingException.class)
    public ResponseEntity<ErrorResponse> handleSelfBooking(
            com.ospaulos.vupth.domain.attendance.exception.SelfBookingException ex, HttpServletRequest req) {
        log.warn("[422] SelfBooking | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SELF_BOOKING_NOT_ALLOWED");
    }

    @ExceptionHandler(SwapNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleSwapNotAllowed(
            SwapNotAllowedException ex, HttpServletRequest req) {
        log.warn("[422] SwapNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_NOT_ALLOWED");
    }

    @ExceptionHandler(SwapRequestNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleSwapRequestNotFound(
            SwapRequestNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] SwapRequestNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "QUEUE_SWAP_NOT_FOUND");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.swap.exception.SwapDurationIncompatibleException.class)
    public ResponseEntity<ErrorResponse> handleSwapDurationIncompatible(
            com.ospaulos.vupth.domain.queue.swap.exception.SwapDurationIncompatibleException ex,
            HttpServletRequest req) {
        log.warn("[422] SwapDurationIncompatible | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_DURATION_INCOMPATIBLE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException.class)
    public ResponseEntity<ErrorResponse> handleSwapUnavailable(
            com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] SwapUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SWAP_UNAVAILABLE");
    }

    @ExceptionHandler(SwapOfferNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleSwapOfferNotAllowed(
            SwapOfferNotAllowedException ex, HttpServletRequest req) {
        log.warn("[422] SwapOfferNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_OFFER_NOT_ALLOWED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferAlreadyOpenException.class)
    public ResponseEntity<ErrorResponse> handleSwapOfferAlreadyOpen(
            com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferAlreadyOpenException ex,
            HttpServletRequest req) {
        log.warn("[409] SwapOfferAlreadyOpen | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "QUEUE_SWAP_OFFER_ALREADY_OPEN");
    }

    @ExceptionHandler(SwapOfferNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleSwapOfferNotFound(
            SwapOfferNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] SwapOfferNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "QUEUE_SWAP_OFFER_NOT_FOUND");
    }

    /** politica-de-preco-com-ciencia (DEC-100): 409 com a versao e o prazo, para o Partner abrir a tela da politica. */
    @ExceptionHandler(com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException.class)
    public ResponseEntity<PricePolicyErrorResponse> handlePricePolicy(
            com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException ex, HttpServletRequest req) {
        log.warn("[{}] PricePolicy {} | {} {}", ex.getStatus(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(ex.getStatus()).body(new PricePolicyErrorResponse(
                ex.getStatus(), ex.getMessage(), ex.getCode(), OffsetDateTime.now(), ex.getPolicyVersion(), ex.getDeadlineAt()));
    }

    public record PricePolicyErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("policy_version") Integer policyVersion,
            @com.fasterxml.jackson.annotation.JsonProperty("deadline_at") OffsetDateTime deadlineAt) {
    }

    @ExceptionHandler(ProfessionalNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalNotFound(
            ProfessionalNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ProfessionalNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "PROFESSIONAL_NOT_FOUND");
    }

    @ExceptionHandler(ClientNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleClientNotFound(
            ClientNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ClientNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "CLIENT_NOT_FOUND");
    }

    @ExceptionHandler(OwnerNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleOwnerNotFound(
            OwnerNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] OwnerNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "OWNER_NOT_FOUND");
    }

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleUserNotFound(
            UserNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] UserNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "USER_NOT_FOUND");
    }

    @ExceptionHandler(ServiceItemNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleServiceItemNotFound(
            ServiceItemNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ServiceItemNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "SERVICE_ITEM_NOT_FOUND");
    }

    @ExceptionHandler(AttendanceServiceItemNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAttendanceServiceItemNotFound(
            AttendanceServiceItemNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AttendanceServiceItemNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ATTENDANCE_SERVICE_ITEM_NOT_FOUND");
    }

    @ExceptionHandler(AffiliationNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAffiliationNotFound(
            AffiliationNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AffiliationNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "AFFILIATION_NOT_FOUND");
    }

    @ExceptionHandler(ClientNotInQueueException.class)
    public ResponseEntity<ErrorResponse> handleClientNotInQueue(
            ClientNotInQueueException ex, HttpServletRequest req) {
        log.warn("[404] ClientNotInQueue | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "CLIENT_NOT_IN_QUEUE");
    }

    @ExceptionHandler(RefreshTokenNotFound.class)
    public ResponseEntity<ErrorResponse> handleRefreshTokenNotFound(
            RefreshTokenNotFound ex, HttpServletRequest req) {
        log.warn("[404] RefreshTokenNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "REFRESH_TOKEN_NOT_FOUND");
    }

    // ─────────────────────────────────────────────
    // 400 BAD REQUEST — business rule / invalid state
    // ─────────────────────────────────────────────

    @ExceptionHandler(AttendanceInvalidStatusException.class)
    public ResponseEntity<ErrorResponse> handleInvalidStatus(
            AttendanceInvalidStatusException ex, HttpServletRequest req) {
        log.warn("[400] AttendanceInvalidStatus | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "ATTENDANCE_INVALID_STATUS");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest req) {
        log.warn("[400] IllegalArgument | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_ARGUMENT");
    }

    @ExceptionHandler(InvalidIntervalTimeException.class)
    public ResponseEntity<ErrorResponse> handleInvalidIntervalTime(
            InvalidIntervalTimeException ex, HttpServletRequest req) {
        log.warn("[400] InvalidIntervalTime | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INTERVAL_INVALID_TIME");
    }

    @ExceptionHandler(IntervalNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleIntervalNotFound(
            IntervalNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] IntervalNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "INTERVAL_NOT_FOUND");
    }

    @ExceptionHandler(EmailsAreTheSameException.class)
    public ResponseEntity<ErrorResponse> handleEmailsSame(
            EmailsAreTheSameException ex, HttpServletRequest req) {
        log.warn("[400] EmailsAreTheSame | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "EMAILS_ARE_THE_SAME");
    }

    @ExceptionHandler(InvalidBirthDateException.class)
    public ResponseEntity<ErrorResponse> handleInvalidBirthDate(
            InvalidBirthDateException ex, HttpServletRequest req) {
        log.warn("[400] InvalidBirthDate | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_BIRTH_DATE");
    }

    @ExceptionHandler(NoFieldsToUpdateException.class)
    public ResponseEntity<ErrorResponse> handleNoFieldsToUpdate(
            NoFieldsToUpdateException ex, HttpServletRequest req) {
        log.warn("[400] NoFieldsToUpdate | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "NO_FIELDS_TO_UPDATE");
    }

    // ─────────────────────────────────────────────
    // 401 UNAUTHORIZED
    // ─────────────────────────────────────────────

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ErrorResponse> handleBadCredentials(
            BadCredentialsException ex, HttpServletRequest req) {
        log.warn("[401] BadCredentials | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Invalid email or password", "BAD_CREDENTIALS");
    }

    /**
     * E-mail sem conta (BAK-6 · D2): no login fica 401, como a senha errada (o app ja trata 401 ali),
     * so que com o code proprio; no "esqueci minha senha", 404.
     */
    @ExceptionHandler(EmailNotRegisteredException.class)
    public ResponseEntity<ErrorResponse> handleEmailNotRegistered(
            EmailNotRegisteredException ex, HttpServletRequest req) {
        HttpStatus status = req.getRequestURI().endsWith("/auth/login") ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND;
        log.warn("[{}] EmailNotRegistered | {} {}", status.value(), req.getMethod(), req.getRequestURI());
        return build(status, "E-mail not registered", "EMAIL_NOT_FOUND");
    }

    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<ErrorResponse> handleDisabled(
            DisabledException ex, HttpServletRequest req) {
        log.warn("[401] AccountDisabled | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Account is disabled", "ACCOUNT_DISABLED");
    }

    @ExceptionHandler(LockedException.class)
    public ResponseEntity<ErrorResponse> handleLocked(
            LockedException ex, HttpServletRequest req) {
        log.warn("[401] AccountLocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Account is locked", "ACCOUNT_LOCKED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.client.exception.PenaltyLimitException.class)
    public ResponseEntity<PenaltyLimitErrorResponse> handlePenaltyLimit(
            com.ospaulos.vupth.domain.client.exception.PenaltyLimitException ex, HttpServletRequest req) {
        log.warn("[409] PenaltyLimit | {} {} | multas={}", req.getMethod(), req.getRequestURI(), ex.getPenalties().size());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new PenaltyLimitErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "PENALTY_LIMIT_REACHED", OffsetDateTime.now(),
                ex.getLimit(), ex.getTotal(), ex.getPenalties(), ex.getPaymentId()));
    }

    /** 409 do limite de multas: o limite, o total, cada multa e o pagamento avulso vigente (para reabrir o Pix). */
    public record PenaltyLimitErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            int limit,
            java.math.BigDecimal total,
            java.util.List<com.ospaulos.vupth.api.client.dto.response.PenaltyChargeResponse> penalties,
            @com.fasterxml.jackson.annotation.JsonProperty("payment_id") java.util.UUID paymentId) {
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.client.exception.PenaltyPaymentException.class)
    public ResponseEntity<ErrorResponse> handlePenaltyPayment(
            com.ospaulos.vupth.domain.client.exception.PenaltyPaymentException ex, HttpServletRequest req) {
        log.warn("[{}] PenaltyPayment {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.infrastructure.asaas.AsaasException.class)
    public ResponseEntity<ErrorResponse> handleAsaas(
            com.ospaulos.vupth.infrastructure.asaas.AsaasException ex, HttpServletRequest req) {
        log.warn("[{}] Asaas {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.infrastructure.security.jwt.token.TestTokenException.class)
    public ResponseEntity<ErrorResponse> handleTestToken(
            com.ospaulos.vupth.infrastructure.security.jwt.token.TestTokenException ex, HttpServletRequest req) {
        log.warn("[{}] TestToken {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.testrun.exception.TestRunException.class)
    public ResponseEntity<ErrorResponse> handleTestRun(
            com.ospaulos.vupth.domain.testrun.exception.TestRunException ex, HttpServletRequest req) {
        log.warn("[409] TestRun {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return build("TEST_RUN_NOT_FOUND".equals(ex.getCode()) ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.admin.exception.AdminInvitationException.class)
    public ResponseEntity<ErrorResponse> handleAdminInvitation(
            com.ospaulos.vupth.domain.admin.exception.AdminInvitationException ex, HttpServletRequest req) {
        log.warn("[{}] AdminInvitation {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.admin.exception.AdminTotpException.class)
    public ResponseEntity<ErrorResponse> handleAdminTotp(
            com.ospaulos.vupth.domain.admin.exception.AdminTotpException ex, HttpServletRequest req) {
        log.warn("[{}] AdminTotp {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.openwatch.exception.OpenWatchException.class)
    public ResponseEntity<ErrorResponse> handleOpenWatch(
            com.ospaulos.vupth.domain.openwatch.exception.OpenWatchException ex, HttpServletRequest req) {
        log.warn("[{}] OpenWatch {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.feedback.exception.FeedbackLimitException.class)
    public ResponseEntity<ErrorResponse> handleFeedbackLimit(
            com.ospaulos.vupth.domain.feedback.exception.FeedbackLimitException ex, HttpServletRequest req) {
        log.warn("[429] FeedbackLimit | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), "FEEDBACK_LIMIT");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.support.exception.SupportDailyLimitException.class)
    public ResponseEntity<ErrorResponse> handleSupportDailyLimit(
            com.ospaulos.vupth.domain.support.exception.SupportDailyLimitException ex, HttpServletRequest req) {
        log.warn("[429] SupportDailyLimit | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), "SUPPORT_DAILY_LIMIT");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.OwnerStoreLimitException.class)
    public ResponseEntity<ErrorResponse> handleOwnerStoreLimit(
            com.ospaulos.vupth.domain.establishment.exception.OwnerStoreLimitException ex, HttpServletRequest req) {
        log.warn("[409] OwnerStoreLimit | {} {} | limite={}", req.getMethod(), req.getRequestURI(), ex.getLimit());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OWNER_STORE_LIMIT");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.support.exception.InvalidArticleSlugException.class)
    public ResponseEntity<ErrorResponse> handleInvalidArticleSlug(
            com.ospaulos.vupth.domain.support.exception.InvalidArticleSlugException ex, HttpServletRequest req) {
        log.warn("[422] InvalidArticleSlug | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INVALID_ARTICLE_SLUG");
    }

    @ExceptionHandler(com.ospaulos.vupth.api.user.exception.PasswordPolicyException.class)
    public ResponseEntity<PasswordPolicyErrorResponse> handlePasswordPolicy(
            com.ospaulos.vupth.api.user.exception.PasswordPolicyException ex, HttpServletRequest req) {
        log.warn("[422] PasswordPolicy {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(new PasswordPolicyErrorResponse(
                HttpStatus.UNPROCESSABLE_ENTITY.value(), ex.getMessage(), ex.getCode(), OffsetDateTime.now(),
                PasswordPolicy.MIN_CHARS, PasswordPolicy.MAX_CHARS));
    }

    @ExceptionHandler(InvalidCurrentPasswordException.class)
    public ResponseEntity<ErrorResponse> handleInvalidCurrentPassword(
            InvalidCurrentPasswordException ex, HttpServletRequest req) {
        log.warn("[401] InvalidCurrentPassword | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNAUTHORIZED, "Current password does not match", "CURRENT_PASSWORD_INVALID");
    }

    @ExceptionHandler(InvalidResetCodeException.class)
    public ResponseEntity<ErrorResponse> handleInvalidResetCode(
            InvalidResetCodeException ex, HttpServletRequest req) {
        log.warn("[400] InvalidResetCode | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.BAD_REQUEST, "Invalid password reset code", "RESET_CODE_INVALID");
    }

    @ExceptionHandler(ResetCodeExpiredException.class)
    public ResponseEntity<ErrorResponse> handleResetCodeExpired(
            ResetCodeExpiredException ex, HttpServletRequest req) {
        log.warn("[400] ResetCodeExpired | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.BAD_REQUEST, "Password reset code expired", "RESET_CODE_EXPIRED");
    }

    @ExceptionHandler(RefreshTokenInvalidException.class)
    public ResponseEntity<ErrorResponse> handleRefreshTokenInvalid(
            RefreshTokenInvalidException ex, HttpServletRequest req) {
        log.warn("[401] RefreshTokenInvalid | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, ex.getMessage(), "REFRESH_TOKEN_INVALID");
    }

    // ─────────────────────────────────────────────
    // 403 FORBIDDEN
    // ─────────────────────────────────────────────

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] AccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, "Access denied", "ACCESS_DENIED");
    }

    @ExceptionHandler(AffiliationAccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAffiliationAccessDenied(
            AffiliationAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] AffiliationAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "AFFILIATION_ACCESS_DENIED");
    }

    @ExceptionHandler(EstablishmentAccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentAccess(
            EstablishmentAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] EstablishmentAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ESTABLISHMENT_ACCESS_DENIED");
    }

    @ExceptionHandler(ProfessionalNotAffiliatedException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalNotAffiliated(
            ProfessionalNotAffiliatedException ex, HttpServletRequest req) {
        log.warn("[403] ProfessionalNotAffiliated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "PROFESSIONAL_NOT_AFFILIATED");
    }

    @ExceptionHandler(NotAProfessionalException.class)
    public ResponseEntity<ErrorResponse> handleNotAProfessional(
            NotAProfessionalException ex, HttpServletRequest req) {
        log.warn("[403] NotAProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "NOT_A_PROFESSIONAL");
    }

    // ─────────────────────────────────────────────
    // 409 CONFLICT
    // ─────────────────────────────────────────────

    @ExceptionHandler(EmailNotAvailableException.class)
    public ResponseEntity<ErrorResponse> handleEmailNotAvailable(
            EmailNotAvailableException ex, HttpServletRequest req) {
        log.warn("[409] EmailNotAvailable | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "EMAIL_NOT_AVAILABLE");
    }

    @ExceptionHandler(SwapAlreadyPendingException.class)
    public ResponseEntity<ErrorResponse> handleSwapAlreadyPending(
            SwapAlreadyPendingException ex, HttpServletRequest req) {
        log.warn("[409] SwapAlreadyPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "QUEUE_SWAP_ALREADY_PENDING");
    }

    @ExceptionHandler(UserAlreadyProfessionalException.class)
    public ResponseEntity<ErrorResponse> handleAlreadyProfessional(
            UserAlreadyProfessionalException ex, HttpServletRequest req) {
        log.warn("[409] UserAlreadyProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "USER_ALREADY_PROFESSIONAL");
    }

    @ExceptionHandler(AffiliationAlreadyPendingException.class)
    public ResponseEntity<ErrorResponse> handleAffiliationAlreadyPending(
            AffiliationAlreadyPendingException ex, HttpServletRequest req) {
        log.warn("[409] AffiliationAlreadyPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AFFILIATION_ALREADY_PENDING");
    }

    @ExceptionHandler(ProfessionalAlreadyAffiliatedException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalAlreadyAffiliated(
            ProfessionalAlreadyAffiliatedException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAlreadyAffiliated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_ALREADY_AFFILIATED");
    }

    @ExceptionHandler(AttendanceAlreadyInProgressException.class)
    public ResponseEntity<ErrorResponse> handleAlreadyInProgress(
            AttendanceAlreadyInProgressException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyInProgress | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_IN_PROGRESS");
    }

    @ExceptionHandler(AttendanceAlreadyCancelledException.class)
    public ResponseEntity<ErrorResponse> handleAlreadyCancelled(
            AttendanceAlreadyCancelledException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyCancelled | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_CANCELLED");
    }

    @ExceptionHandler(AttendanceCancelNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleCancelNotAllowed(
            AttendanceCancelNotAllowedException ex, HttpServletRequest req) {
        log.warn("[403] AttendanceCancelNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ATTENDANCE_CANCEL_NOT_ALLOWED");
    }

    @ExceptionHandler(AttendanceAlreadyRatedException.class)
    public ResponseEntity<ErrorResponse> handleAlreadyRated(
            AttendanceAlreadyRatedException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyRated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_RATED");
    }

    @ExceptionHandler(ServiceItemAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleServiceItemExists(
            ServiceItemAlreadyExistsException ex, HttpServletRequest req) {
        log.warn("[409] ServiceItemAlreadyExists | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SERVICE_ITEM_ALREADY_EXISTS");
    }

    @ExceptionHandler(ServiceTypeKeywordAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleServiceTypeKeywordExists(
            ServiceTypeKeywordAlreadyExistsException ex, HttpServletRequest req) {
        log.warn("[409] ServiceTypeKeywordAlreadyExists | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SERVICE_TYPE_KEYWORD_ALREADY_EXISTS");
    }

    // Apagar a conta (Partner S19) — bloqueio TEMPORARIO: ha fila/atendimento vivo com terceiros.
    // A mensagem diz o que fazer para destravar; nunca e um "esta conta nao pode ser apagada".
    // exclusao-por-link: vencido, usado, morto por senhas erradas ou inexistente — a tela oferece pedir outro.
    @ExceptionHandler(AccountDeletionLinkInvalidException.class)
    public ResponseEntity<ErrorResponse> handleAccountDeletionLinkInvalid(
            AccountDeletionLinkInvalidException ex, HttpServletRequest req) {
        log.warn("[410] AccountDeletionLinkInvalid | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.GONE, ex.getMessage(), "ACCOUNT_DELETION_LINK_INVALID");
    }

    // desativar-conta: os mesmos portoes do apagar, com o codigo proprio.
    @ExceptionHandler(AccountDeactivateNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleAccountDeactivateNotAllowed(
            AccountDeactivateNotAllowedException ex, HttpServletRequest req) {
        log.warn("[409] AccountDeactivateNotAllowed | {} {} — {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ACCOUNT_DEACTIVATE_NOT_ALLOWED");
    }

    // desativar-conta, "so consultar": a conta desativada le, mas nao opera — o app oferece "Reativar".
    @ExceptionHandler(AccountDeactivatedException.class)
    public ResponseEntity<ErrorResponse> handleAccountDeactivated(AccountDeactivatedException ex, HttpServletRequest req) {
        log.warn("[403] AccountDeactivated | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ACCOUNT_DEACTIVATED");
    }

    // desativar-conta: loja desativada pelo dono (ou removida) nao recebe fila, pedido nem agendamento.
    @ExceptionHandler(EstablishmentUnavailableException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentUnavailable(
            EstablishmentUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, "This establishment is not available right now.", "ESTABLISHMENT_UNAVAILABLE");
    }

    // DEC-273: profissional sem CPF depois do prazo do Asaas nao recebe cliente; o cliente escolhe outro.
    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalUnavailable(
            com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, "This professional is not available right now.", "PROFESSIONAL_UNAVAILABLE");
    }

    // desativar-conta (d): dono com loja nao apaga a conta — passa a posse ou apaga a loja antes.
    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.OwnerMustTransferException.class)
    public ResponseEntity<ErrorResponse> handleOwnerMustTransfer(
            com.ospaulos.vupth.domain.establishment.exception.OwnerMustTransferException ex, HttpServletRequest req) {
        log.warn("[409] OwnerMustTransfer | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OWNER_MUST_TRANSFER");
    }

    // desativar-conta, passar a posse: cada recusa ja traz o status e o codigo do contrato.
    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.transfer.OwnershipTransferException.class)
    public ResponseEntity<ErrorResponse> handleOwnershipTransfer(
            com.ospaulos.vupth.domain.establishment.transfer.OwnershipTransferException ex, HttpServletRequest req) {
        log.warn("[{}] OwnershipTransfer {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(AccountDeleteNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleAccountDeleteNotAllowed(
            AccountDeleteNotAllowedException ex, HttpServletRequest req) {
        log.warn("[409] AccountDeleteNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ACCOUNT_DELETE_NOT_ALLOWED");
    }

    @ExceptionHandler(ProfessionalHasActiveAttendancesException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalHasActiveAttendances(
            ProfessionalHasActiveAttendancesException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalHasActiveAttendances | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_HAS_ACTIVE_ATTENDANCES");
    }

    // S1 fatia 3 — fila fechada (accepting_new=false): cliente novo nao entra na fila viva.
    @ExceptionHandler(ProfessionalNotAcceptingNewException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalNotAcceptingNew(
            ProfessionalNotAcceptingNewException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalNotAcceptingNew | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_NOT_ACCEPTING_NEW");
    }

    @ExceptionHandler(ProfessionalHasNoServiceException.class)
    public ResponseEntity<ErrorResponse> handleProfessionalHasNoService(
            ProfessionalHasNoServiceException ex, HttpServletRequest req) {
        log.warn("[422] ProfessionalHasNoService | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PROFESSIONAL_HAS_NO_SERVICE");
    }

    @ExceptionHandler(IntervalConflictException.class)
    public ResponseEntity<ErrorResponse> handleIntervalConflict(
            IntervalConflictException ex, HttpServletRequest req) {
        log.warn("[409] IntervalConflict | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "INTERVAL_CONFLICT");
    }

    /** 409 do apagar a loja (DEC-173): o codigo do primeiro impedimento e a lista de todos. */
    public record DeleteBlockedErrorResponse(
            int status,
            String message,
            String code,
            java.util.List<com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException.Blocker> blockers,
            OffsetDateTime timestamp) {
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException.class)
    public ResponseEntity<DeleteBlockedErrorResponse> handleEstablishmentDeleteBlocked(
            com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentDeleteBlocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new DeleteBlockedErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), ex.getCode(), ex.getBlockers(), OffsetDateTime.now()));
    }

    @ExceptionHandler(EstablishmentHasActiveAttendancesException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentHasActiveAttendances(
            EstablishmentHasActiveAttendancesException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentHasActiveAttendances | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_HAS_ACTIVE_ATTENDANCES");
    }

    @ExceptionHandler(EstablishmentNotOpenException.class)
    public ResponseEntity<ErrorResponse> handleEstablishmentNotOpen(
            EstablishmentNotOpenException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentNotOpen | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_NOT_OPEN");
    }

    /**
     * Item #38 — duplo ingresso na fila. 409 e nao 422: o corpo esta correto e o mesmo request vale
     * daqui a pouco, quando o atendimento atual terminar. O log carrega os ids; a mensagem ao
     * usuario, nao.
     */
    @ExceptionHandler(AttendanceNoRoomForServiceException.class)
    public ResponseEntity<ErrorResponse> handleAttendanceNoRoomForService(
            AttendanceNoRoomForServiceException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceNoRoomForService | {} {} | attendance={}",
                req.getMethod(), req.getRequestURI(), ex.getAttendanceId());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_NO_ROOM_FOR_SERVICE");
    }

    @ExceptionHandler(ClientAlreadyInQueueException.class)
    public ResponseEntity<ErrorResponse> handleClientAlreadyInQueue(
            ClientAlreadyInQueueException ex, HttpServletRequest req) {
        log.warn("[409] ClientAlreadyInQueue | {} {} | cliente={} profissional={}",
                req.getMethod(), req.getRequestURI(), ex.getClientId(), ex.getProfessionalId());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CLIENT_ALREADY_IN_QUEUE");
    }

    // ─── pagamento-pix (10/10) ───

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentPendingException.class)
    public ResponseEntity<PaymentPendingErrorResponse> handlePaymentPending(
            com.ospaulos.vupth.domain.payment.exception.PaymentPendingException ex, HttpServletRequest req) {
        log.warn("[409] PaymentPending | {} {} | pendencias={}", req.getMethod(), req.getRequestURI(),
                ex.getPending().count());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new PaymentPendingErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "PAYMENT_PENDING",
                ex.getPending().count(), ex.getPending().total(), ex.getPending().items(), OffsetDateTime.now()));
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentNotAvailableException.class)
    public ResponseEntity<ErrorResponse> handlePaymentNotAvailable(
            com.ospaulos.vupth.domain.payment.exception.PaymentNotAvailableException ex, HttpServletRequest req) {
        log.warn("[409] PaymentNotAvailable | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PAYMENT_NOT_AVAILABLE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentInvalidStatusException.class)
    public ResponseEntity<ErrorResponse> handlePaymentInvalidStatus(
            com.ospaulos.vupth.domain.payment.exception.PaymentInvalidStatusException ex, HttpServletRequest req) {
        log.warn("[409] PaymentInvalidStatus | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PAYMENT_INVALID_STATUS");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PaymentAccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handlePaymentAccessDenied(
            com.ospaulos.vupth.domain.payment.exception.PaymentAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] PaymentAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "PAYMENT_ACCESS_DENIED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.campaign.exception.CampaignException.class)
    public ResponseEntity<ErrorResponse> handleCampaign(
            com.ospaulos.vupth.domain.campaign.exception.CampaignException ex, HttpServletRequest req) {
        log.warn("[{}] Campaign {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.fitin.exception.FitInException.class)
    public ResponseEntity<ErrorResponse> handleFitIn(
            com.ospaulos.vupth.domain.attendance.fitin.exception.FitInException ex, HttpServletRequest req) {
        log.warn("[{}] FitIn {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.vacancy.exception.VacancyException.class)
    public ResponseEntity<ErrorResponse> handleVacancy(
            com.ospaulos.vupth.domain.queue.vacancy.exception.VacancyException ex, HttpServletRequest req) {
        log.warn("[{}] Vacancy {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.feature.AppFeatureNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAppFeatureNotFound(
            com.ospaulos.vupth.domain.feature.AppFeatureNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AppFeatureNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "APP_FEATURE_NOT_FOUND");
    }

    /** aceite-dos-termos-da-virada (DEC-323): o app mandou o "Li" de uma versao velha dos termos. */
    @ExceptionHandler(com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.class)
    public ResponseEntity<ErrorResponse> handleTermsVersionOutdated(
            com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException ex, HttpServletRequest req) {
        log.warn("[409] {} | {} {}", com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.CODE, req.getMethod(),
                req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.CODE);
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.class)
    public ResponseEntity<ErrorResponse> handleTermsNotRead(
            com.ospaulos.vupth.domain.terms.exception.TermsNotReadException ex, HttpServletRequest req) {
        log.warn("[409] {} | {} {}", com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.CODE, req.getMethod(),
                req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.CODE);
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.referral.exception.ReferralException.class)
    public ResponseEntity<ErrorResponse> handleReferral(
            com.ospaulos.vupth.domain.referral.exception.ReferralException ex, HttpServletRequest req) {
        log.warn("[{}] Referral {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException.class)
    public ResponseEntity<ErrorResponse> handlePixKeyNotSet(
            com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException ex, HttpServletRequest req) {
        log.warn("[404] PixKeyNotSet | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "PIX_KEY_NOT_SET");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.user.exception.CpfInvalidException.class)
    public ResponseEntity<ErrorResponse> handleCpfInvalid(
            com.ospaulos.vupth.domain.user.exception.CpfInvalidException ex, HttpServletRequest req) {
        log.warn("[422] CpfInvalid | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "CPF_INVALID");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException.class)
    public ResponseEntity<ErrorResponse> handleAccountIncomplete(
            com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException ex, HttpServletRequest req) {
        log.warn("[422] AccountIncomplete | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ACCOUNT_INCOMPLETE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.payment.exception.PixKeyInvalidException.class)
    public ResponseEntity<ErrorResponse> handlePixKeyInvalid(
            com.ospaulos.vupth.domain.payment.exception.PixKeyInvalidException ex, HttpServletRequest req) {
        log.warn("[422] PixKeyInvalid | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PIX_KEY_INVALID");
    }

    // ─────────────────────────────────────────────
    // 422 UNPROCESSABLE ENTITY — field validation
    // ─────────────────────────────────────────────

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

    // ─────────────────────────────────────────────
    // 500 INTERNAL SERVER ERROR — fallback
    // ─────────────────────────────────────────────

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

    // ─────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message, String code) {
        return ResponseEntity.status(status)
                .body(new ErrorResponse(status.value(), message, code, OffsetDateTime.now()));
    }

    /** 422 da senha (DEC-79): traz o minimo e o maximo para os apps mostrarem. */
    public record PasswordPolicyErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("min_length") int minLength,
            @com.fasterxml.jackson.annotation.JsonProperty("max_length") int maxLength) {
    }

    public record ErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp) {
    }

    /** 409 da ciencia da multa: o valor vem junto para o app mostrar o aviso Sim / Nao. */
    public record ExitPenaltyErrorResponse(
            int status,
            String message,
            String code,
            java.math.BigDecimal exitPenaltyValue,
            OffsetDateTime timestamp) {
    }

    /** 409 PAYMENT_PENDING: a pendencia vem junto, para o app mostrar o que falta pagar (pagamento-pix). */
    public record PaymentPendingErrorResponse(
            int status,
            String message,
            String code,
            int count,
            java.math.BigDecimal total,
            java.util.List<com.ospaulos.vupth.api.payment.dto.response.PendingPaymentsResponse.Item> items,
            OffsetDateTime timestamp) {
    }

    public record ValidationErrorResponse(
            int status,
            String message,
            String code,
            Map<String, String> fieldErrors,
            OffsetDateTime timestamp) {
    }
}
