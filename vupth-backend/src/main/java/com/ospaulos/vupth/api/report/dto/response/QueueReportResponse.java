package com.ospaulos.vupth.api.report.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * dados-da-fila-no-relatorio (DEC-310): {@code GET /professional/me/reports/queue}. A saida da fila, a resposta a queda brusca
 * e a previsao ao longo do tempo, do proprio profissional, no periodo. A posicao so vem com a exibicao de posicao ligada.
 *
 * @param positionShown a exibicao de posicao do profissional; desligada, todo {@code position} vem nulo
 */
public record QueueReportResponse(
        @JsonProperty("position_shown") boolean positionShown,
        Left left,
        @JsonProperty("sudden_drop") SuddenDrop suddenDrop,
        Forecast forecast) {

    /**
     * Saidas da fila sem atendimento, pela hora da saida.
     *
     * @param items as mais recentes primeiro, ate {@value com.ospaulos.vupth.domain.report.service.impl.QueueReportService#MAX_ITEMS}
     */
    public record Left(
            long total,
            @JsonProperty("by_client") long byClient,
            @JsonProperty("by_professional") long byProfessional,
            @JsonProperty("avg_waited_minutes") Double avgWaitedMinutes,
            List<LeftItem> items) {
    }

    /**
     * @param by            CLIENT (o cliente saiu ou cancelou) ou PROFESSIONAL (o profissional tirou)
     * @param waitedMinutes da entrada na fila ate a saida
     * @param expectedStart o horario previsto no momento da saida
     * @param position      a posicao na espera no momento da saida (1 = o proximo); nula com a exibicao desligada
     */
    public record LeftItem(
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("left_at") OffsetDateTime leftAt,
            String by,
            @JsonProperty("waited_minutes") Long waitedMinutes,
            @JsonProperty("expected_start") OffsetDateTime expectedStart,
            Integer position) {
    }

    /**
     * Quedas bruscas avisadas no periodo e o que o cliente respondeu.
     *
     * @param responses OK, NEED_TIME, PASS_TURN, LEFT, VACANCY_TAKEN e NO_RESPONSE, sempre os seis
     */
    public record SuddenDrop(long total, Map<String, Long> responses) {
    }

    /**
     * A previsao ao longo da espera dos atendimentos finalizados que comecaram no periodo. Erro = inicio real menos a previsao,
     * em minutos e em valor absoluto (adiantado ou atrasado conta igual). Nulo quando nao ha historico.
     *
     * @param attendances        quantos finalizados tem historico de previsao
     * @param avgChanges         media de previsoes registradas por atendimento
     * @param firstErrorAvgMinutes erro medio da primeira previsao (a da entrada)
     * @param lastErrorAvgMinutes  erro medio da ultima previsao antes de comecar
     */
    public record Forecast(
            long attendances,
            @JsonProperty("avg_changes") Double avgChanges,
            @JsonProperty("first_error_avg_minutes") Double firstErrorAvgMinutes,
            @JsonProperty("last_error_avg_minutes") Double lastErrorAvgMinutes) {
    }
}
