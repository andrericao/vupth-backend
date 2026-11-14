package com.ospaulos.vupth.domain.shared;

import java.time.LocalDate;

/**
 * Teto de busca (teto-de-busca-12-meses, BAK-10): uma consulta de historico ou relatorio cobre no maximo 12 meses.
 * Acima disso o servidor recusa com {@code 422 PERIOD_TOO_LONG}; a tela limita o seletor e manda quem precisa de mais
 * ao Suporte, entao o usuario nao chega a ver o erro.
 *
 * <p>So recusa o que o chamador <b>pediu</b>: com as duas datas, o intervalo entre elas; so com {@code dateFrom}, dele
 * ate hoje. Sem datas (ou so com {@code dateTo}) nada muda por enquanto — o app em campo ainda nao manda o periodo.</p>
 */
public final class SearchPeriod {

    public static final int MAX_MONTHS = 12;

    private SearchPeriod() {
    }

    /** @throws PeriodTooLongException quando o periodo pedido passa de {@value #MAX_MONTHS} meses */
    public static void check(LocalDate dateFrom, LocalDate dateTo, LocalDate today) {
        if (dateFrom == null) {
            return;
        }
        LocalDate end = dateTo != null ? dateTo : today;
        if (end.isAfter(dateFrom.plusMonths(MAX_MONTHS))) {
            throw new PeriodTooLongException(
                    "period must be at most " + MAX_MONTHS + " months, got " + dateFrom + " to " + end);
        }
    }

    /** Periodo com hora (Painel: {@code from}/{@code to}); a mesma regra, pelo dia da operacao. */
    public static void check(java.time.OffsetDateTime from, java.time.OffsetDateTime to) {
        check(from == null ? null : BusinessClock.dateAt(from), to == null ? null : BusinessClock.dateAt(to));
    }

    /** O mesmo, com o hoje da operacao (America/Sao_Paulo). */
    public static void check(LocalDate dateFrom, LocalDate dateTo) {
        check(dateFrom, dateTo, BusinessClock.today());
    }
}
