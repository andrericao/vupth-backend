package com.ospaulos.vupth.web.rest.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

/** Painel, suporte, recursos, observacao e testes. Parte do {@link GlobalExceptionHandler} (modularizar-arquivos, DEC-376). */
public interface PlatformErrors extends ErrorHandling {

    @ExceptionHandler(com.ospaulos.vupth.domain.shared.storage.StorageNotConfiguredException.class)
    default ResponseEntity<ErrorResponse> handleStorageNotConfigured(
            com.ospaulos.vupth.domain.shared.storage.StorageNotConfiguredException ex, HttpServletRequest req) {
        log.error("[503] StorageNotConfigured | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage(), "STORAGE_NOT_CONFIGURED");
    }

    @ExceptionHandler(com.ospaulos.vupth.infrastructure.security.jwt.token.TestTokenException.class)
    default ResponseEntity<ErrorResponse> handleTestToken(
            com.ospaulos.vupth.infrastructure.security.jwt.token.TestTokenException ex, HttpServletRequest req) {
        log.warn("[{}] TestToken {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.testrun.exception.TestRunException.class)
    default ResponseEntity<ErrorResponse> handleTestRun(
            com.ospaulos.vupth.domain.testrun.exception.TestRunException ex, HttpServletRequest req) {
        log.warn("[409] TestRun {} | {} {}", ex.getCode(), req.getMethod(), req.getRequestURI());
        return build("TEST_RUN_NOT_FOUND".equals(ex.getCode()) ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT,
                ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.admin.exception.AdminInvitationException.class)
    default ResponseEntity<ErrorResponse> handleAdminInvitation(
            com.ospaulos.vupth.domain.admin.exception.AdminInvitationException ex, HttpServletRequest req) {
        log.warn("[{}] AdminInvitation {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.admin.exception.AdminTotpException.class)
    default ResponseEntity<ErrorResponse> handleAdminTotp(
            com.ospaulos.vupth.domain.admin.exception.AdminTotpException ex, HttpServletRequest req) {
        log.warn("[{}] AdminTotp {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.openwatch.exception.OpenWatchException.class)
    default ResponseEntity<ErrorResponse> handleOpenWatch(
            com.ospaulos.vupth.domain.openwatch.exception.OpenWatchException ex, HttpServletRequest req) {
        log.warn("[{}] OpenWatch {} | {} {}", ex.getStatus().value(), ex.getCode(), req.getMethod(), req.getRequestURI());
        return build(ex.getStatus(), ex.getMessage(), ex.getCode());
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.feedback.exception.FeedbackLimitException.class)
    default ResponseEntity<ErrorResponse> handleFeedbackLimit(
            com.ospaulos.vupth.domain.feedback.exception.FeedbackLimitException ex, HttpServletRequest req) {
        log.warn("[429] FeedbackLimit | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), "FEEDBACK_LIMIT");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.support.exception.SupportDailyLimitException.class)
    default ResponseEntity<ErrorResponse> handleSupportDailyLimit(
            com.ospaulos.vupth.domain.support.exception.SupportDailyLimitException ex, HttpServletRequest req) {
        log.warn("[429] SupportDailyLimit | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), "SUPPORT_DAILY_LIMIT");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.support.exception.InvalidArticleSlugException.class)
    default ResponseEntity<ErrorResponse> handleInvalidArticleSlug(
            com.ospaulos.vupth.domain.support.exception.InvalidArticleSlugException ex, HttpServletRequest req) {
        log.warn("[422] InvalidArticleSlug | {} {}", req.getMethod(), req.getRequestURI());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage(), "INVALID_ARTICLE_SLUG");
    }

    @ExceptionHandler(com.ospaulos.vupth.domain.feature.AppFeatureNotFoundException.class)
    default ResponseEntity<ErrorResponse> handleAppFeatureNotFound(
            com.ospaulos.vupth.domain.feature.AppFeatureNotFoundException ex, HttpServletRequest req) {
        log.warn("[404] AppFeatureNotFound | {} {} | {}", req.getMethod(), req.getRequestURI(), ex.getMessage());
        return build(HttpStatus.NOT_FOUND, ex.getMessage(), "APP_FEATURE_NOT_FOUND");
    }
}
