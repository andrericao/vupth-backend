package com.ospaulos.vupth.web.rest.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.OffsetDateTime;

/** O que os tratadores por assunto usam em comum: o corpo do erro e o log (com o nome de sempre, o do GlobalExceptionHandler). */
public interface ErrorHandling {

    Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    default ResponseEntity<ErrorResponse> build(HttpStatus status, String message, String code) {
        return ResponseEntity.status(status)
                .body(new ErrorResponse(status.value(), message, code, OffsetDateTime.now()));
    }

    record ErrorResponse(
            int status,
            String message,
            String code,
            OffsetDateTime timestamp) {
    }
}
