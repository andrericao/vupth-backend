package com.ospaulos.vupth.web.rest.exception;

import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyCancelledException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyInProgressException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceAlreadyRatedException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceCancelNotAllowedException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceInvalidStatusException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNoRoomForServiceException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceServiceItemNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.ClientAlreadyInQueueException;
import com.ospaulos.vupth.domain.attendance.exception.ExitPenaltyNotAcknowledgedException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionBeforeQueueEndException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionHorizonExceededException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionOutsideBusinessHoursException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionOutsideProfessionalHoursException;
import com.ospaulos.vupth.domain.attendance.exception.ProfessionalAgendaFullException;
import com.ospaulos.vupth.domain.attendance.exception.ServiceItemNotOfProfessionalException;
import com.ospaulos.vupth.domain.attendance.exception.TargetTimeNotFeasibleException;
import com.ospaulos.vupth.domain.interval.exception.IntervalConflictException;
import com.ospaulos.vupth.domain.interval.exception.IntervalNotFoundException;
import com.ospaulos.vupth.domain.interval.exception.InvalidIntervalTimeException;
import com.ospaulos.vupth.domain.queue.exception.ClientNotInQueueException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotAllowedException;
import com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferNotFoundException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapAlreadyPendingException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapNotAllowedException;
import com.ospaulos.vupth.domain.queue.swap.exception.SwapRequestNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.time.OffsetDateTime;

/** Fila, atendimento, agenda, pedido, troca de vez e intervalo. Parte do {@link GlobalExceptionHandler} (modularizar-arquivos, DEC-376). */
public interface AttendanceErrors extends ErrorHandling {

    @ExceptionHandler(AttendanceNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleAttendanceNotFound(
            AttendanceNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AttendanceNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ATTENDANCE_NOT_FOUND");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.NoShowException.class)
    default ResponseEntity<NoShowErrorResponse> handleNoShow(
            com.ospaulos.vupth.domain.attendance.exception.NoShowException ex, HttpServletRequest req) {
        log.warn("[409] NoShow {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new NoShowErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), ex.getCode(), OffsetDateTime.now(), ex.getAvailableAt(),
                ex.getAvailableAt() == null ? null
                        : Math.max(0, java.time.Duration.between(OffsetDateTime.now(), ex.getAvailableAt()).getSeconds())));
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.NoShowRemovedException.class)
    default ResponseEntity<ErrorResponse> handleNoShowRemoved(
            com.ospaulos.vupth.domain.attendance.exception.NoShowRemovedException ex, HttpServletRequest req) {
        log.warn("[410] NoShowRemoved | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.GONE, ex.getMessage(), "NO_SHOW_REMOVED");
    }

    @ExceptionHandler(ExitPenaltyNotAcknowledgedException.class)
    default ResponseEntity<ExitPenaltyErrorResponse> handleExitPenaltyNotAcknowledged(
            ExitPenaltyNotAcknowledgedException ex, HttpServletRequest req) {
        log.warn("[409] ExitPenaltyNotAcknowledged | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ExitPenaltyErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), "EXIT_PENALTY_NOT_ACKNOWLEDGED",
                ex.getExitPenaltyValue(), OffsetDateTime.now()));
    }

    @ExceptionHandler(TargetTimeNotFeasibleException.class)
    default ResponseEntity<ErrorResponse> handleTargetTimeNotFeasible(
            TargetTimeNotFeasibleException ex, HttpServletRequest req) {
        log.warn("[422] TargetTimeNotFeasible | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_TARGET_NOT_FEASIBLE");
    }

    @ExceptionHandler(IntentionOutsideProfessionalHoursException.class)
    default ResponseEntity<ErrorResponse> handleIntentionOutsideProfessionalHours(
            IntentionOutsideProfessionalHoursException ex, HttpServletRequest req) {
        log.warn("[422] IntentionOutsideProfessionalHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_OUTSIDE_PROFESSIONAL_HOURS");
    }

    @ExceptionHandler(IntentionOutsideBusinessHoursException.class)
    default ResponseEntity<ErrorResponse> handleIntentionOutsideBusinessHours(
            IntentionOutsideBusinessHoursException ex, HttpServletRequest req) {
        log.warn("[422] IntentionOutsideBusinessHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_OUTSIDE_BUSINESS_HOURS");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaSlotTakenException.class)
    default ResponseEntity<ErrorResponse> handleAgendaSlotTaken(
            com.ospaulos.vupth.domain.attendance.exception.AgendaSlotTakenException ex, HttpServletRequest req) {
        log.warn("[409] AgendaSlotTaken | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_SLOT_TAKEN");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingClientNameRequiredException.class)
    default ResponseEntity<ErrorResponse> handleBookingClientNameRequired(
            com.ospaulos.vupth.domain.attendance.exception.BookingClientNameRequiredException ex, HttpServletRequest req) {
        log.warn("[422] BookingClientNameRequired | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BOOKING_CLIENT_NAME_REQUIRED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingClientNotKnownException.class)
    default ResponseEntity<ErrorResponse> handleBookingClientNotKnown(
            com.ospaulos.vupth.domain.attendance.exception.BookingClientNotKnownException ex, HttpServletRequest req) {
        log.warn("[422] BookingClientNotKnown | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BOOKING_CLIENT_NOT_KNOWN");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.BookingNotCancellableException.class)
    default ResponseEntity<ErrorResponse> handleBookingNotCancellable(
            com.ospaulos.vupth.domain.attendance.exception.BookingNotCancellableException ex, HttpServletRequest req) {
        log.warn("[409] BookingNotCancellable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "BOOKING_NOT_CANCELLABLE");
    }

    /** agenda-pelo-profissional (DEC-299): o aviso do conflito com a lista; o app pergunta e reenvia com confirm_conflict. */
    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException.class)
    default ResponseEntity<AgendaConflictResponse> handleAgendaConflict(
            com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException ex, HttpServletRequest req) {
        log.warn("[409] AgendaConflict | {} {}", req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new AgendaConflictResponse(HttpStatus.CONFLICT.value(),
                ex.getMessage(), "AGENDA_CONFLICT", OffsetDateTime.now(), ex.getConflicts()));
    }

    @ExceptionHandler(IntentionHorizonExceededException.class)
    default ResponseEntity<ErrorResponse> handleIntentionHorizonExceeded(
            IntentionHorizonExceededException ex, HttpServletRequest req) {
        log.warn("[422] IntentionHorizonExceeded | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_HORIZON_EXCEEDED");
    }

    @ExceptionHandler(IntentionBeforeQueueEndException.class)
    default ResponseEntity<ErrorResponse> handleIntentionBeforeQueueEnd(
            IntentionBeforeQueueEndException ex, HttpServletRequest req) {
        log.warn("[422] IntentionBeforeQueueEnd | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INTENTION_BEFORE_QUEUE_END");
    }

    @ExceptionHandler(ProfessionalAgendaFullException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalAgendaFull(
            ProfessionalAgendaFullException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAgendaFull | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_AGENDA_FULL");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.startcode.StartCodeException.class)
    default ResponseEntity<ErrorResponse> handleStartCode(
            com.ospaulos.vupth.domain.attendance.startcode.StartCodeException ex, HttpServletRequest req) {
        log.warn("[422] StartCode {} | {} {}", ex.code(), req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), ex.code());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.CutRequestNotPendingException.class)
    default ResponseEntity<ErrorResponse> handleCutRequestNotPending(
            com.ospaulos.vupth.domain.attendance.exception.CutRequestNotPendingException ex, HttpServletRequest req) {
        log.warn("[409] CutRequestNotPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CUT_REQUEST_NOT_PENDING");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException.class)
    default ResponseEntity<ErrorResponse> handleAgendaSlotRequested(
            com.ospaulos.vupth.domain.attendance.exception.AgendaSlotRequestedException ex, HttpServletRequest req) {
        log.warn("[409] AgendaSlotRequested | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_SLOT_REQUESTED");
    }

    /** DEC-460 e DEC-461: pedido com horario em dia liberado ou de folga. */
    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.CutRequestDayException.class)
    default ResponseEntity<ErrorResponse> handleCutRequestDay(
            com.ospaulos.vupth.domain.attendance.exception.CutRequestDayException ex, HttpServletRequest req) {
        log.warn("[422] {} | {} {} | {}", ex.getCode(), req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.CutRequestExpiredException.class)
    default ResponseEntity<ErrorResponse> handleCutRequestExpired(
            com.ospaulos.vupth.domain.attendance.exception.CutRequestExpiredException ex, HttpServletRequest req) {
        log.warn("[409] CutRequestExpired | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CUT_REQUEST_EXPIRED");
    }

    @ExceptionHandler(ServiceItemNotOfProfessionalException.class)
    default ResponseEntity<ErrorResponse> handleServiceItemNotOfProfessional(
            ServiceItemNotOfProfessionalException ex, HttpServletRequest req) {
        log.warn("[422] ServiceItemNotOfProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SERVICE_ITEM_NOT_OF_PROFESSIONAL");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.exception.SelfBookingException.class)
    default ResponseEntity<ErrorResponse> handleSelfBooking(
            com.ospaulos.vupth.domain.attendance.exception.SelfBookingException ex, HttpServletRequest req) {
        log.warn("[422] SelfBooking | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "SELF_BOOKING_NOT_ALLOWED");
    }

    @ExceptionHandler(SwapNotAllowedException.class)
    default ResponseEntity<ErrorResponse> handleSwapNotAllowed(
            SwapNotAllowedException ex, HttpServletRequest req) {
        log.warn("[422] SwapNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_NOT_ALLOWED");
    }

    @ExceptionHandler(SwapRequestNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleSwapRequestNotFound(
            SwapRequestNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] SwapRequestNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "QUEUE_SWAP_NOT_FOUND");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.swap.exception.SwapDurationIncompatibleException.class)
    default ResponseEntity<ErrorResponse> handleSwapDurationIncompatible(
            com.ospaulos.vupth.domain.queue.swap.exception.SwapDurationIncompatibleException ex,
            HttpServletRequest req) {
        log.warn("[422] SwapDurationIncompatible | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_DURATION_INCOMPATIBLE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException.class)
    default ResponseEntity<ErrorResponse> handleSwapUnavailable(
            com.ospaulos.vupth.domain.queue.swap.exception.SwapUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] SwapUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SWAP_UNAVAILABLE");
    }

    @ExceptionHandler(SwapOfferNotAllowedException.class)
    default ResponseEntity<ErrorResponse> handleSwapOfferNotAllowed(
            SwapOfferNotAllowedException ex, HttpServletRequest req) {
        log.warn("[422] SwapOfferNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "QUEUE_SWAP_OFFER_NOT_ALLOWED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferAlreadyOpenException.class)
    default ResponseEntity<ErrorResponse> handleSwapOfferAlreadyOpen(
            com.ospaulos.vupth.domain.queue.offer.exception.SwapOfferAlreadyOpenException ex,
            HttpServletRequest req) {
        log.warn("[409] SwapOfferAlreadyOpen | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "QUEUE_SWAP_OFFER_ALREADY_OPEN");
    }

    @ExceptionHandler(SwapOfferNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleSwapOfferNotFound(
            SwapOfferNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] SwapOfferNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "QUEUE_SWAP_OFFER_NOT_FOUND");
    }

    @ExceptionHandler(AttendanceServiceItemNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleAttendanceServiceItemNotFound(
            AttendanceServiceItemNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AttendanceServiceItemNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ATTENDANCE_SERVICE_ITEM_NOT_FOUND");
    }

    @ExceptionHandler(ClientNotInQueueException.class)
    default ResponseEntity<ErrorResponse> handleClientNotInQueue(
            ClientNotInQueueException ex, HttpServletRequest req) {
        log.warn("[404] ClientNotInQueue | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "CLIENT_NOT_IN_QUEUE");
    }

    @ExceptionHandler(AttendanceInvalidStatusException.class)
    default ResponseEntity<ErrorResponse> handleInvalidStatus(
            AttendanceInvalidStatusException ex, HttpServletRequest req) {
        log.warn("[400] AttendanceInvalidStatus | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "ATTENDANCE_INVALID_STATUS");
    }

    @ExceptionHandler(InvalidIntervalTimeException.class)
    default ResponseEntity<ErrorResponse> handleInvalidIntervalTime(
            InvalidIntervalTimeException ex, HttpServletRequest req) {
        log.warn("[400] InvalidIntervalTime | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INTERVAL_INVALID_TIME");
    }

    @ExceptionHandler(IntervalNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleIntervalNotFound(
            IntervalNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] IntervalNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "INTERVAL_NOT_FOUND");
    }

    @ExceptionHandler(SwapAlreadyPendingException.class)
    default ResponseEntity<ErrorResponse> handleSwapAlreadyPending(
            SwapAlreadyPendingException ex, HttpServletRequest req) {
        log.warn("[409] SwapAlreadyPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "QUEUE_SWAP_ALREADY_PENDING");
    }

    /** deixar-agindo (DEC-539): o {@code REVIEW_IN_PROGRESS} diz quem esta em revisao; nos outros codigos os dois campos nao saem. */
    record ProcessingErrorResponse(
            int status, String message, String code, java.time.OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            @com.fasterxml.jackson.annotation.JsonProperty("attendance_id") java.util.UUID attendanceId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            @com.fasterxml.jackson.annotation.JsonProperty("client_name") String clientName) {
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.processing.ProcessingException.class)
    default ResponseEntity<ProcessingErrorResponse> handleProcessing(
            com.ospaulos.vupth.domain.attendance.processing.ProcessingException ex, HttpServletRequest req) {
        log.warn("[{}] {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(ex.getStatus()).body(new ProcessingErrorResponse(ex.getStatus().value(), ex.getMessage(),
                ex.getCode(), java.time.OffsetDateTime.now(), ex.getAttendanceId(), ex.getClientName()));
    }

    @ExceptionHandler(AttendanceAlreadyInProgressException.class)
    default ResponseEntity<ErrorResponse> handleAlreadyInProgress(
            AttendanceAlreadyInProgressException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyInProgress | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_IN_PROGRESS");
    }

    @ExceptionHandler(AttendanceAlreadyCancelledException.class)
    default ResponseEntity<ErrorResponse> handleAlreadyCancelled(
            AttendanceAlreadyCancelledException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyCancelled | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_CANCELLED");
    }

    @ExceptionHandler(AttendanceCancelNotAllowedException.class)
    default ResponseEntity<ErrorResponse> handleCancelNotAllowed(
            AttendanceCancelNotAllowedException ex, HttpServletRequest req) {
        log.warn("[403] AttendanceCancelNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ATTENDANCE_CANCEL_NOT_ALLOWED");
    }

    @ExceptionHandler(AttendanceAlreadyRatedException.class)
    default ResponseEntity<ErrorResponse> handleAlreadyRated(
            AttendanceAlreadyRatedException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceAlreadyRated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_ALREADY_RATED");
    }

    @ExceptionHandler(IntervalConflictException.class)
    default ResponseEntity<ErrorResponse> handleIntervalConflict(
            IntervalConflictException ex, HttpServletRequest req) {
        log.warn("[409] IntervalConflict | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "INTERVAL_CONFLICT");
    }

    /**
     * Item #38 — duplo ingresso na fila. 409 e nao 422: o corpo esta correto e o mesmo request vale
     * daqui a pouco, quando o atendimento atual terminar. O log carrega os ids; a mensagem ao
     * usuario, nao.
     */
    @ExceptionHandler(AttendanceNoRoomForServiceException.class)
    default ResponseEntity<ErrorResponse> handleAttendanceNoRoomForService(
            AttendanceNoRoomForServiceException ex, HttpServletRequest req) {
        log.warn("[409] AttendanceNoRoomForService | {} {} | attendance={}",
                req.getMethod(), req.getRequestURI(), ex.getAttendanceId());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ATTENDANCE_NO_ROOM_FOR_SERVICE");
    }

    @ExceptionHandler(ClientAlreadyInQueueException.class)
    default ResponseEntity<ErrorResponse> handleClientAlreadyInQueue(
            ClientAlreadyInQueueException ex, HttpServletRequest req) {
        log.warn("[409] ClientAlreadyInQueue | {} {} | cliente={} profissional={}",
                req.getMethod(), req.getRequestURI(), ex.getClientId(), ex.getProfessionalId());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "CLIENT_ALREADY_IN_QUEUE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.attendance.fitin.exception.FitInException.class)
    default ResponseEntity<ErrorResponse> handleFitIn(
            com.ospaulos.vupth.domain.attendance.fitin.exception.FitInException ex, HttpServletRequest req) {
        log.warn("[{}] FitIn {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.queue.vacancy.exception.VacancyException.class)
    default ResponseEntity<ErrorResponse> handleVacancy(
            com.ospaulos.vupth.domain.queue.vacancy.exception.VacancyException ex, HttpServletRequest req) {
        log.warn("[{}] Vacancy {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    /** 409 da falta: com {@code available_at} (a hora a partir da qual o botao vale), quando for cedo. */
    record NoShowErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("available_at") OffsetDateTime availableAt,
            @com.fasterxml.jackson.annotation.JsonProperty("seconds_left") Long secondsLeft) {
    }

    record AgendaConflictResponse(int status, String message, String code, OffsetDateTime timestamp,
            java.util.List<com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException.Conflict> conflicts) {
    }

    /** 409 da ciencia da multa: o valor vem junto para o app mostrar o aviso Sim / Nao. */
    record ExitPenaltyErrorResponse(
            int status,
            String message,
            String code,
            java.math.BigDecimal exitPenaltyValue,
            OffsetDateTime timestamp) {
    }
}
