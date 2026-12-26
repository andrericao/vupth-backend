package com.ospaulos.vupth.web.rest.exception;

import com.ospaulos.vupth.api.professional.exception.UserAlreadyProfessionalException;
import com.ospaulos.vupth.domain.address.exception.InvalidCoordinatesException;
import com.ospaulos.vupth.domain.address.exception.InvalidUfException;
import com.ospaulos.vupth.domain.address.exception.ReverseGeocodeNotFoundException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationAccessDeniedException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationAlreadyPendingException;
import com.ospaulos.vupth.domain.affiliation.exception.AffiliationNotFoundException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentHasActiveAttendancesException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentHoursRequiredException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotOpenException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotReadyException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException;
import com.ospaulos.vupth.domain.establishment.exception.InvalidBusinessHoursException;
import com.ospaulos.vupth.domain.establishment.exception.InvalidShowcaseFilterException;
import com.ospaulos.vupth.domain.professional.exception.NotAProfessionalException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalAlreadyAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHasActiveAttendancesException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHasNoServiceException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHoursOutsideEstablishmentException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAcceptingNewException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemAlreadyExistsException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceTypeKeywordAlreadyExistsException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.time.OffsetDateTime;

/** Loja, profissional, vinculo, endereco, servicos e politica de preco. Parte do {@link GlobalExceptionHandler} (modularizar-arquivos, DEC-376). */
public interface EstablishmentErrors extends ErrorHandling {

    @ExceptionHandler(EstablishmentNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentNotFound(
            EstablishmentNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] EstablishmentNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "ESTABLISHMENT_NOT_FOUND");
    }

    @ExceptionHandler(ReverseGeocodeNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleReverseGeocodeNotFound(
            ReverseGeocodeNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ReverseGeocodeNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "GEOCODING_ADDRESS_NOT_FOUND");
    }

    @ExceptionHandler(InvalidCoordinatesException.class)
    default ResponseEntity<ErrorResponse> handleInvalidCoordinates(
            InvalidCoordinatesException ex, HttpServletRequest req) {
        log.warn("[422] InvalidCoordinates | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ADDRESS_INVALID_COORDINATES");
    }

    @ExceptionHandler(InvalidShowcaseFilterException.class)
    default ResponseEntity<ErrorResponse> handleInvalidShowcaseFilter(
            InvalidShowcaseFilterException ex, HttpServletRequest req) {
        log.warn("[422] InvalidShowcaseFilter | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_INVALID_FILTER");
    }

    @ExceptionHandler(InvalidUfException.class)
    default ResponseEntity<ErrorResponse> handleInvalidUf(
            InvalidUfException ex, HttpServletRequest req) {
        log.warn("[422] InvalidUf | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ADDRESS_INVALID_UF");
    }

    @ExceptionHandler(EstablishmentNotReadyException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentNotReady(
            EstablishmentNotReadyException ex, HttpServletRequest req) {
        log.warn("[422] EstablishmentNotReady | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_NOT_READY");
    }

    @ExceptionHandler(InvalidBusinessHoursException.class)
    default ResponseEntity<ErrorResponse> handleInvalidBusinessHours(
            InvalidBusinessHoursException ex, HttpServletRequest req) {
        log.warn("[422] InvalidBusinessHours | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "BUSINESS_HOURS_INVALID");
    }

    @ExceptionHandler(EstablishmentHoursRequiredException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentHoursRequired(
            EstablishmentHoursRequiredException ex, HttpServletRequest req) {
        log.warn("[422] EstablishmentHoursRequired | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "ESTABLISHMENT_HOURS_REQUIRED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.ProfessionalAgendaOnlyException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalAgendaOnly(
            com.ospaulos.vupth.domain.professional.exception.ProfessionalAgendaOnlyException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAgendaOnly | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_AGENDA_ONLY");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.OperationModeLockedException.class)
    default ResponseEntity<ErrorResponse> handleOperationModeLocked(
            com.ospaulos.vupth.domain.professional.exception.OperationModeLockedException ex, HttpServletRequest req) {
        log.warn("[409] OperationModeLocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OPERATION_MODE_LOCKED");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.EstablishmentNobodyWorkingException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentNobodyWorking(
            com.ospaulos.vupth.domain.establishment.exception.EstablishmentNobodyWorkingException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentNobodyWorking | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_NOBODY_WORKING");
    }

    @ExceptionHandler(ProfessionalHoursOutsideEstablishmentException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalHoursOutsideEstablishment(
            ProfessionalHoursOutsideEstablishmentException ex, HttpServletRequest req) {
        log.warn("[422] ProfessionalHoursOutsideEstablishment | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PROFESSIONAL_HOURS_OUTSIDE_ESTABLISHMENT");
    }

    /** politica-de-preco-com-ciencia (DEC-100): 409 com a versao e o prazo, para o Partner abrir a tela da politica. */
    @ExceptionHandler(com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException.class)
    default ResponseEntity<PricePolicyErrorResponse> handlePricePolicy(
            com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException ex, HttpServletRequest req) {
        log.warn("[{}] PricePolicy {} | {} {}", ex.getStatus(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(ex.getStatus()).body(new PricePolicyErrorResponse(
                ex.getStatus(), ex.getMessage(), ex.getCode(), OffsetDateTime.now()));
    }

    @ExceptionHandler(ProfessionalNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalNotFound(
            ProfessionalNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ProfessionalNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "PROFESSIONAL_NOT_FOUND");
    }

    @ExceptionHandler(ServiceItemNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleServiceItemNotFound(
            ServiceItemNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ServiceItemNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "SERVICE_ITEM_NOT_FOUND");
    }

    @ExceptionHandler(AffiliationNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleAffiliationNotFound(
            AffiliationNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AffiliationNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "AFFILIATION_NOT_FOUND");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.LeaveEstablishmentFirstException.class)
    default ResponseEntity<ErrorResponse> handleLeaveEstablishmentFirst(
            com.ospaulos.vupth.domain.establishment.exception.LeaveEstablishmentFirstException ex, HttpServletRequest req) {
        log.warn("[409] LeaveEstablishmentFirst | {} {} | loja atual={}", req.getMethod(), req.getRequestURI(), ex.getCurrentEstablishmentId());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "LEAVE_ESTABLISHMENT_FIRST");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.OwnerStoreLimitException.class)
    default ResponseEntity<ErrorResponse> handleOwnerStoreLimit(
            com.ospaulos.vupth.domain.establishment.exception.OwnerStoreLimitException ex, HttpServletRequest req) {
        log.warn("[409] OwnerStoreLimit | {} {} | limite={}", req.getMethod(), req.getRequestURI(), ex.getLimit());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OWNER_STORE_LIMIT");
    }

    @ExceptionHandler(AffiliationAccessDeniedException.class)
    default ResponseEntity<ErrorResponse> handleAffiliationAccessDenied(
            AffiliationAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] AffiliationAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "AFFILIATION_ACCESS_DENIED");
    }

    @ExceptionHandler(EstablishmentAccessDeniedException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentAccess(
            EstablishmentAccessDeniedException ex, HttpServletRequest req) {
        log.warn("[403] EstablishmentAccessDenied | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ESTABLISHMENT_ACCESS_DENIED");
    }

    @ExceptionHandler(ProfessionalNotAffiliatedException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalNotAffiliated(
            ProfessionalNotAffiliatedException ex, HttpServletRequest req) {
        log.warn("[403] ProfessionalNotAffiliated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "PROFESSIONAL_NOT_AFFILIATED");
    }

    @ExceptionHandler(NotAProfessionalException.class)
    default ResponseEntity<ErrorResponse> handleNotAProfessional(
            NotAProfessionalException ex, HttpServletRequest req) {
        log.warn("[403] NotAProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "NOT_A_PROFESSIONAL");
    }

    @ExceptionHandler(UserAlreadyProfessionalException.class)
    default ResponseEntity<ErrorResponse> handleAlreadyProfessional(
            UserAlreadyProfessionalException ex, HttpServletRequest req) {
        log.warn("[409] UserAlreadyProfessional | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "USER_ALREADY_PROFESSIONAL");
    }

    @ExceptionHandler(AffiliationAlreadyPendingException.class)
    default ResponseEntity<ErrorResponse> handleAffiliationAlreadyPending(
            AffiliationAlreadyPendingException ex, HttpServletRequest req) {
        log.warn("[409] AffiliationAlreadyPending | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AFFILIATION_ALREADY_PENDING");
    }

    @ExceptionHandler(ProfessionalAlreadyAffiliatedException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalAlreadyAffiliated(
            ProfessionalAlreadyAffiliatedException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalAlreadyAffiliated | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_ALREADY_AFFILIATED");
    }

    @ExceptionHandler(ServiceItemAlreadyExistsException.class)
    default ResponseEntity<ErrorResponse> handleServiceItemExists(
            ServiceItemAlreadyExistsException ex, HttpServletRequest req) {
        log.warn("[409] ServiceItemAlreadyExists | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SERVICE_ITEM_ALREADY_EXISTS");
    }

    @ExceptionHandler(ServiceTypeKeywordAlreadyExistsException.class)
    default ResponseEntity<ErrorResponse> handleServiceTypeKeywordExists(
            ServiceTypeKeywordAlreadyExistsException ex, HttpServletRequest req) {
        log.warn("[409] ServiceTypeKeywordAlreadyExists | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "SERVICE_TYPE_KEYWORD_ALREADY_EXISTS");
    }

    // desativar-conta: loja desativada pelo dono (ou removida) nao recebe fila, pedido nem agendamento.
    @ExceptionHandler(EstablishmentUnavailableException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentUnavailable(
            EstablishmentUnavailableException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentUnavailable | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, "This establishment is not available right now.", "ESTABLISHMENT_UNAVAILABLE");
    }

    // desativar-conta (d): dono com loja nao apaga a conta — passa a posse ou apaga a loja antes.
    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.OwnerMustTransferException.class)
    default ResponseEntity<ErrorResponse> handleOwnerMustTransfer(
            com.ospaulos.vupth.domain.establishment.exception.OwnerMustTransferException ex, HttpServletRequest req) {
        log.warn("[409] OwnerMustTransfer | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "OWNER_MUST_TRANSFER");
    }

    // desativar-conta, passar a posse: cada recusa ja traz o status e o codigo do contrato.
    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.transfer.OwnershipTransferException.class)
    default ResponseEntity<ErrorResponse> handleOwnershipTransfer(
            com.ospaulos.vupth.domain.establishment.transfer.OwnershipTransferException ex, HttpServletRequest req) {
        log.warn("[{}] OwnershipTransfer {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(ProfessionalHasActiveAttendancesException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalHasActiveAttendances(
            ProfessionalHasActiveAttendancesException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalHasActiveAttendances | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_HAS_ACTIVE_ATTENDANCES");
    }

    // DEC-583 — "Agenda liberada" desligada no dia: agendamento novo nao entra; quem ja agendou continua.
    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.AgendaNotAcceptingNewException.class)
    default ResponseEntity<ErrorResponse> handleAgendaNotAcceptingNew(
            com.ospaulos.vupth.domain.professional.exception.AgendaNotAcceptingNewException ex, HttpServletRequest req) {
        log.warn("[409] AgendaNotAcceptingNew | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_NOT_ACCEPTING_NEW");
    }

    // DEC-585 — o toggle "Agenda liberada" e so de quem so usa agenda.
    @ExceptionHandler(com.ospaulos.vupth.domain.professional.exception.AgendaToggleWithQueueException.class)
    default ResponseEntity<ErrorResponse> handleAgendaToggleWithQueue(
            com.ospaulos.vupth.domain.professional.exception.AgendaToggleWithQueueException ex, HttpServletRequest req) {
        log.warn("[409] AgendaToggleWithQueue | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "AGENDA_TOGGLE_WITH_QUEUE");
    }

    // S1 fatia 3 — fila fechada (accepting_new=false): cliente novo nao entra na fila viva.
    @ExceptionHandler(ProfessionalNotAcceptingNewException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalNotAcceptingNew(
            ProfessionalNotAcceptingNewException ex, HttpServletRequest req) {
        log.warn("[409] ProfessionalNotAcceptingNew | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "PROFESSIONAL_NOT_ACCEPTING_NEW");
    }

    @ExceptionHandler(ProfessionalHasNoServiceException.class)
    default ResponseEntity<ErrorResponse> handleProfessionalHasNoService(
            ProfessionalHasNoServiceException ex, HttpServletRequest req) {
        log.warn("[422] ProfessionalHasNoService | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "PROFESSIONAL_HAS_NO_SERVICE");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException.class)
    default ResponseEntity<DeleteBlockedErrorResponse> handleEstablishmentDeleteBlocked(
            com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentDeleteBlocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new DeleteBlockedErrorResponse(
                HttpStatus.CONFLICT.value(), ex.getMessage(), ex.getCode(), ex.getBlockers(), OffsetDateTime.now()));
    }

    @ExceptionHandler(EstablishmentHasActiveAttendancesException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentHasActiveAttendances(
            EstablishmentHasActiveAttendancesException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentHasActiveAttendances | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_HAS_ACTIVE_ATTENDANCES");
    }

    @ExceptionHandler(EstablishmentNotOpenException.class)
    default ResponseEntity<ErrorResponse> handleEstablishmentNotOpen(
            EstablishmentNotOpenException ex, HttpServletRequest req) {
        log.warn("[409] EstablishmentNotOpen | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ESTABLISHMENT_NOT_OPEN");
    }

    record PricePolicyErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp) {
    }

    /** 409 do apagar a loja (DEC-173): o codigo do primeiro impedimento e a lista de todos. */
    record DeleteBlockedErrorResponse(
            int status,
            String message,
            String code,
            java.util.List<com.ospaulos.vupth.domain.establishment.exception.EstablishmentDeleteBlockedException.Blocker> blockers,
            OffsetDateTime timestamp) {
    }
}
