package com.ospaulos.vupth.domain.testing;

import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Direction;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Part;
import com.ospaulos.vupth.domain.testing.TestAccountService.ExpectedLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** conta-de-teste-do-saldo: o gabarito fecha sozinho e os cortes caem sempre no mes corrente. */
class TestAccountServiceTest {

    private static final OffsetDateTime MONTH = OffsetDateTime.parse("2026-12-01T00:00:00-03:00");

    @Test
    @DisplayName("gabarito: as linhas somam o saldo, e as partes de cada corte somam o que o cliente pagou")
    void expectedAddsUp() {
        BigDecimal total = BigDecimal.ZERO;
        for (ExpectedLine line : TestAccountService.EXPECTED.statement()) {
            total = line.direction() == Direction.IN ? total.add(line.amount()) : total.subtract(line.amount());
            if (line.parts() != null) {
                assertThat(line.parts().stream().map(Part::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                        .as(line.clientFirstName()).isEqualByComparingTo(line.paidAmount());
            }
        }
        assertThat(total).isEqualByComparingTo(TestAccountService.EXPECTED.balance());
    }

    @Test
    @DisplayName("horarios: 20 em 20 minutos; na madrugada do dia 1o ficam no mes corrente, na mesma ordem")
    void alwaysInTheCurrentMonth() {
        OffsetDateTime noon = OffsetDateTime.parse("2026-12-18T12:00:00-03:00");
        assertThat(TestAccountService.endOf(noon, MONTH, 5)).isEqualTo(noon.minusMinutes(100));

        OffsetDateTime night = MONTH.plusMinutes(30);
        OffsetDateTime previous = MONTH.minusNanos(1);
        for (int order = 5; order >= 1; order--) {
            OffsetDateTime end = TestAccountService.endOf(night, MONTH, order);
            assertThat(end).isAfter(previous).isBefore(night);
            previous = end;
        }
    }
}
