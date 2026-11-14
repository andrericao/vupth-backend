package com.ospaulos.vupth.unit.shared;

import com.ospaulos.vupth.domain.shared.PeriodTooLongException;
import com.ospaulos.vupth.domain.shared.SearchPeriod;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** teto-de-busca-12-meses (BAK-10): o periodo pedido cobre no maximo 12 meses. */
@DisplayName("SearchPeriod — teto de busca de 12 meses")
class SearchPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 13);

    @Test
    @DisplayName("sem datas, ou so com dateTo: nada e recusado (o app em campo ainda nao manda o periodo)")
    void noDates() {
        assertThatCode(() -> SearchPeriod.check(null, null, TODAY)).doesNotThrowAnyException();
        assertThatCode(() -> SearchPeriod.check(null, TODAY, TODAY)).doesNotThrowAnyException();
        assertThatCode(() -> SearchPeriod.check((LocalDate) null, (LocalDate) null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("12 meses exatos passam; um dia a mais e PERIOD_TOO_LONG")
    void twelveMonths() {
        LocalDate from = LocalDate.of(2025, 11, 13);
        assertThatCode(() -> SearchPeriod.check(from, TODAY, TODAY)).doesNotThrowAnyException();
        assertThatThrownBy(() -> SearchPeriod.check(from, TODAY.plusDays(1), TODAY))
                .isInstanceOf(PeriodTooLongException.class)
                .hasMessageContaining("12 months");
    }

    @Test
    @DisplayName("so com dateFrom: conta ate hoje")
    void onlyFrom() {
        assertThatCode(() -> SearchPeriod.check(TODAY.minusMonths(12), null, TODAY)).doesNotThrowAnyException();
        assertThatThrownBy(() -> SearchPeriod.check(TODAY.minusMonths(12).minusDays(1), null, TODAY))
                .isInstanceOf(PeriodTooLongException.class);
        assertThatThrownBy(() -> SearchPeriod.check(LocalDate.of(2020, 1, 1), null))
                .isInstanceOf(PeriodTooLongException.class);
    }

    @Test
    @DisplayName("Painel (from/to com hora): a mesma regra")
    void withTime() {
        java.time.OffsetDateTime to = java.time.OffsetDateTime.parse("2026-11-13T12:00:00-03:00");
        assertThatCode(() -> SearchPeriod.check(to.minusMonths(12), to)).doesNotThrowAnyException();
        assertThatCode(() -> SearchPeriod.check((java.time.OffsetDateTime) null, to)).doesNotThrowAnyException();
        assertThatThrownBy(() -> SearchPeriod.check(to.minusMonths(13), to)).isInstanceOf(PeriodTooLongException.class);
    }
}
