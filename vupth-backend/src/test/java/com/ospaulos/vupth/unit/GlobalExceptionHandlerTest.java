package com.ospaulos.vupth.unit;

import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.payment.exception.PixKeyNotSetException;
import com.ospaulos.vupth.web.rest.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** modularizar-arquivos (DEC-376): os tratadores ficam nas interfaces por assunto, mas o Spring enxerga um so. */
class GlobalExceptionHandlerTest {

    private final ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

    @Test
    @DisplayName("acha o tratador do assunto; o que ninguem trata vai para o geral")
    void resolvesByTopic() {
        assertThat(resolver.resolveMethodByExceptionType(AttendanceNotFoundException.class).getName()).isEqualTo("handleAttendanceNotFound");
        assertThat(resolver.resolveMethodByExceptionType(PixKeyNotSetException.class).getName()).isEqualTo("handlePixKeyNotSet");
        assertThat(resolver.resolveMethodByExceptionType(IllegalStateException.class).getName()).isEqualTo("handleGeneric");
    }

    @Test
    @DisplayName("o proprio erro vale antes da causa: erro inesperado causado por um erro de assunto segue 500")
    void theErrorComesBeforeItsCause() {
        var wrapped = new IllegalStateException(mock(AttendanceNotFoundException.class));
        assertThat(resolver.resolveMethodByThrowable(wrapped).getName()).isEqualTo("handleGeneric");
    }
}
