package com.ospaulos.vupth.unit.terms;

import com.ospaulos.vupth.domain.terms.exception.TermsNotReadException;
import com.ospaulos.vupth.domain.terms.service.TermsReadingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TermsReadingAssertTest {

    private final UUID user = UUID.randomUUID();

    @Test
    @DisplayName("exigida igual a de base: ninguem precisa ler, nada e recusado")
    void baselinePasses() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(Timestamp.class), any(), any())).thenReturn(List.of());
        var service = new TermsReadingService(jdbc, "2026-11-15", "2026-11-15");
        assertThatCode(() -> service.assertRead(user)).doesNotThrowAnyException();
        assertThatCode(() -> service.assertRead(null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("versao nova sem leitura: 409 TERMS_NOT_READ com a versao exigida; com leitura, passa")
    void newVersion() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new TermsReadingService(jdbc, "2026-12-11", "2026-11-15");
        when(jdbc.queryForList(anyString(), eq(Timestamp.class), any(), any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.assertRead(user))
                .isInstanceOf(TermsNotReadException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((TermsNotReadException) e).getRequiredVersion())
                        .isEqualTo("2026-12-11"));

        when(jdbc.queryForList(anyString(), eq(Timestamp.class), any(), any())).thenReturn(List.of(Timestamp.from(Instant.now())));
        assertThatCode(() -> service.assertRead(user)).doesNotThrowAnyException();
    }
}
