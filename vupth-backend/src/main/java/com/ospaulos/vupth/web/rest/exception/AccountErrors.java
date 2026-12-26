package com.ospaulos.vupth.web.rest.exception;

import com.ospaulos.vupth.api.user.exception.AccountDeactivateNotAllowedException;
import com.ospaulos.vupth.api.user.exception.AccountDeactivatedException;
import com.ospaulos.vupth.api.user.exception.AccountDeleteNotAllowedException;
import com.ospaulos.vupth.api.user.exception.AccountDeletionLinkInvalidException;
import com.ospaulos.vupth.api.user.exception.EmailNotAvailableException;
import com.ospaulos.vupth.api.user.exception.EmailsAreTheSameException;
import com.ospaulos.vupth.api.user.exception.InvalidBirthDateException;
import com.ospaulos.vupth.api.user.exception.InvalidCurrentPasswordException;
import com.ospaulos.vupth.api.user.exception.InvalidResetCodeException;
import com.ospaulos.vupth.api.user.exception.NoFieldsToUpdateException;
import com.ospaulos.vupth.api.user.exception.ResetCodeExpiredException;
import com.ospaulos.vupth.api.user.exception.UserNotFoundException;
import com.ospaulos.vupth.api.user.policy.PasswordPolicy;
import com.ospaulos.vupth.domain.client.exception.ClientNotFoundException;
import com.ospaulos.vupth.domain.owner.exception.OwnerNotFoundException;
import com.ospaulos.vupth.domain.refreshToken.exception.RefreshTokenInvalidException;
import com.ospaulos.vupth.domain.refreshToken.exception.RefreshTokenNotFound;
import com.ospaulos.vupth.domain.user.exception.EmailNotRegisteredException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.time.OffsetDateTime;

/** Conta, login, senha, CPF, termos, cliente e dono. Parte do {@link GlobalExceptionHandler} (modularizar-arquivos, DEC-376). */
public interface AccountErrors extends ErrorHandling {

    @ExceptionHandler(com.ospaulos.vupth.domain.user.exception.InvalidProfilePhotoException.class)
    default ResponseEntity<ErrorResponse> handleInvalidProfilePhoto(
            com.ospaulos.vupth.domain.user.exception.InvalidProfilePhotoException ex, HttpServletRequest req) {
        log.warn("[400] InvalidProfilePhoto | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_PROFILE_PHOTO");
    }

    @ExceptionHandler(ClientNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleClientNotFound(
            ClientNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] ClientNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "CLIENT_NOT_FOUND");
    }

    @ExceptionHandler(OwnerNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleOwnerNotFound(
            OwnerNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] OwnerNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "OWNER_NOT_FOUND");
    }

    @ExceptionHandler(UserNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleUserNotFound(
            UserNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] UserNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "USER_NOT_FOUND");
    }

    @ExceptionHandler(RefreshTokenNotFound.class)
    default ResponseEntity<ErrorResponse> handleRefreshTokenNotFound(
            RefreshTokenNotFound ex, HttpServletRequest req) {
        log.warn("[404] RefreshTokenNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "REFRESH_TOKEN_NOT_FOUND");
    }

    @ExceptionHandler(EmailsAreTheSameException.class)
    default ResponseEntity<ErrorResponse> handleEmailsSame(
            EmailsAreTheSameException ex, HttpServletRequest req) {
        log.warn("[400] EmailsAreTheSame | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "EMAILS_ARE_THE_SAME");
    }

    @ExceptionHandler(InvalidBirthDateException.class)
    default ResponseEntity<ErrorResponse> handleInvalidBirthDate(
            InvalidBirthDateException ex, HttpServletRequest req) {
        log.warn("[400] InvalidBirthDate | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "INVALID_BIRTH_DATE");
    }

    @ExceptionHandler(NoFieldsToUpdateException.class)
    default ResponseEntity<ErrorResponse> handleNoFieldsToUpdate(
            NoFieldsToUpdateException ex, HttpServletRequest req) {
        log.warn("[400] NoFieldsToUpdate | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, ex.getMessage(), "NO_FIELDS_TO_UPDATE");
    }

    @ExceptionHandler(BadCredentialsException.class)
    default ResponseEntity<ErrorResponse> handleBadCredentials(
            BadCredentialsException ex, HttpServletRequest req) {
        log.warn("[401] BadCredentials | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Invalid email or password", "BAD_CREDENTIALS");
    }

    /**
     * E-mail sem conta (BAK-6 · D2): no login fica 401, como a senha errada (o app ja trata 401 ali),
     * so que com o code proprio; no "esqueci minha senha", 404.
     */
    @ExceptionHandler(EmailNotRegisteredException.class)
    default ResponseEntity<ErrorResponse> handleEmailNotRegistered(
            EmailNotRegisteredException ex, HttpServletRequest req) {
        HttpStatus status = req.getRequestURI().endsWith("/auth/login") ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND;
        log.warn("[{}] EmailNotRegistered | {} {}", status.value(), req.getMethod(), req.getRequestURI());
        return build(status, "E-mail not registered", "EMAIL_NOT_FOUND");
    }

    @ExceptionHandler(DisabledException.class)
    default ResponseEntity<ErrorResponse> handleDisabled(
            DisabledException ex, HttpServletRequest req) {
        log.warn("[401] AccountDisabled | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Account is disabled", "ACCOUNT_DISABLED");
    }

    @ExceptionHandler(LockedException.class)
    default ResponseEntity<ErrorResponse> handleLocked(
            LockedException ex, HttpServletRequest req) {
        log.warn("[401] AccountLocked | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Account is locked", "ACCOUNT_LOCKED");
    }

    @ExceptionHandler(com.ospaulos.vupth.api.user.exception.PasswordPolicyException.class)
    default ResponseEntity<PasswordPolicyErrorResponse> handlePasswordPolicy(
            com.ospaulos.vupth.api.user.exception.PasswordPolicyException ex, HttpServletRequest req) {
        log.warn("[422] PasswordPolicy {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(new PasswordPolicyErrorResponse(
                HttpStatus.UNPROCESSABLE_ENTITY.value(), ex.getMessage(), ex.getCode(), OffsetDateTime.now(),
                PasswordPolicy.MIN_CHARS, PasswordPolicy.MAX_CHARS));
    }

    @ExceptionHandler(InvalidCurrentPasswordException.class)
    default ResponseEntity<ErrorResponse> handleInvalidCurrentPassword(
            InvalidCurrentPasswordException ex, HttpServletRequest req) {
        log.warn("[401] InvalidCurrentPassword | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNAUTHORIZED, "Current password does not match", "CURRENT_PASSWORD_INVALID");
    }

    @ExceptionHandler(InvalidResetCodeException.class)
    default ResponseEntity<ErrorResponse> handleInvalidResetCode(
            InvalidResetCodeException ex, HttpServletRequest req) {
        log.warn("[400] InvalidResetCode | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.BAD_REQUEST, "Invalid password reset code", "RESET_CODE_INVALID");
    }

    @ExceptionHandler(ResetCodeExpiredException.class)
    default ResponseEntity<ErrorResponse> handleResetCodeExpired(
            ResetCodeExpiredException ex, HttpServletRequest req) {
        log.warn("[400] ResetCodeExpired | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.BAD_REQUEST, "Password reset code expired", "RESET_CODE_EXPIRED");
    }

    @ExceptionHandler(RefreshTokenInvalidException.class)
    default ResponseEntity<ErrorResponse> handleRefreshTokenInvalid(
            RefreshTokenInvalidException ex, HttpServletRequest req) {
        log.warn("[401] RefreshTokenInvalid | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, ex.getMessage(), "REFRESH_TOKEN_INVALID");
    }

    @ExceptionHandler(EmailNotAvailableException.class)
    default ResponseEntity<ErrorResponse> handleEmailNotAvailable(
            EmailNotAvailableException ex, HttpServletRequest req) {
        log.warn("[409] EmailNotAvailable | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "EMAIL_NOT_AVAILABLE");
    }

    // Apagar a conta (Partner S19) — bloqueio TEMPORARIO: ha fila/atendimento vivo com terceiros.
    // A mensagem diz o que fazer para destravar; nunca e um "esta conta nao pode ser apagada".
    // exclusao-por-link: vencido, usado, morto por senhas erradas ou inexistente — a tela oferece pedir outro.
    @ExceptionHandler(AccountDeletionLinkInvalidException.class)
    default ResponseEntity<ErrorResponse> handleAccountDeletionLinkInvalid(
            AccountDeletionLinkInvalidException ex, HttpServletRequest req) {
        log.warn("[410] AccountDeletionLinkInvalid | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.GONE, ex.getMessage(), "ACCOUNT_DELETION_LINK_INVALID");
    }

    // desativar-conta: os mesmos portoes do apagar, com o codigo proprio.
    @ExceptionHandler(AccountDeactivateNotAllowedException.class)
    default ResponseEntity<ErrorResponse> handleAccountDeactivateNotAllowed(
            AccountDeactivateNotAllowedException ex, HttpServletRequest req) {
        log.warn("[409] AccountDeactivateNotAllowed | {} {} — {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ACCOUNT_DEACTIVATE_NOT_ALLOWED");
    }

    // desativar-conta, "so consultar": a conta desativada le, mas nao opera — o app oferece "Reativar".
    @ExceptionHandler(AccountDeactivatedException.class)
    default ResponseEntity<ErrorResponse> handleAccountDeactivated(AccountDeactivatedException ex, HttpServletRequest req) {
        log.warn("[403] AccountDeactivated | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.FORBIDDEN, ex.getMessage(), "ACCOUNT_DEACTIVATED");
    }

    @ExceptionHandler(AccountDeleteNotAllowedException.class)
    default ResponseEntity<ErrorResponse> handleAccountDeleteNotAllowed(
            AccountDeleteNotAllowedException ex, HttpServletRequest req) {
        log.warn("[409] AccountDeleteNotAllowed | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.CONFLICT, ex.getMessage(), "ACCOUNT_DELETE_NOT_ALLOWED");
    }

    /** aceite-dos-termos-da-virada (DEC-323): o app mandou o "Li" de uma versao velha dos termos. */
    @ExceptionHandler(com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.class)
    default ResponseEntity<ErrorResponse> handleTermsVersionOutdated(
            com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException ex, HttpServletRequest req) {
        log.warn("[409] {} | {} {}", com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.CODE, req.getMethod(),
                req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException.CODE);
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.class)
    default ResponseEntity<ErrorResponse> handleTermsNotRead(
            com.ospaulos.vupth.domain.terms.exception.TermsNotReadException ex, HttpServletRequest req) {
        log.warn("[409] {} | {} {}", com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.CODE, req.getMethod(),
                req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), com.ospaulos.vupth.domain.terms.exception.TermsNotReadException.CODE);
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.user.exception.CpfInvalidException.class)
    default ResponseEntity<ErrorResponse> handleCpfInvalid(
            com.ospaulos.vupth.domain.user.exception.CpfInvalidException ex, HttpServletRequest req) {
        log.warn("[422] CpfInvalid | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "CPF_INVALID");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.client.exception.ClientCpfRequiredException.class)
    default ResponseEntity<ErrorResponse> handleClientCpfRequired(
            com.ospaulos.vupth.domain.client.exception.ClientCpfRequiredException ex, HttpServletRequest req) {
        log.warn("[409] ClientCpfRequired | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.CONFLICT, ex.getMessage(), com.ospaulos.vupth.domain.client.exception.ClientCpfRequiredException.CODE);
    }

    /** 422 da senha (DEC-79): traz o minimo e o maximo para os apps mostrarem. */
    record PasswordPolicyErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("min_length") int minLength,
            @com.fasterxml.jackson.annotation.JsonProperty("max_length") int maxLength) {
    }
}
