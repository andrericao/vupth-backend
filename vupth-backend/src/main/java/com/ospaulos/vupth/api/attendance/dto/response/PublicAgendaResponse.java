package com.ospaulos.vupth.api.attendance.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Barra de encaixe (#3 / Client B2): a agenda PUBLICA de um profissional. {@code frame} traz o piso
 * da fila viva ({@code projectedQueueEnd}) e o horario de hoje; o horario dos outros dias sai de
 * {@code GET /establishment/{id}/hours}. {@code blocks} sao os horarios ocupados, ANONIMOS — so inicio,
 * duracao e o tipo: nenhum id, cliente ou servico. {@code type} (agenda-publica-com-expediente):
 * {@code INTENTION} = ja reservado por um agendamento; {@code BREAK} = refeicao ou pausa do profissional,
 * de hoje ate o horizonte do agendamento. O app pula os dois do mesmo jeito. {@code days}: o horario de
 * cada dia ({@link Day}).
 */
public record PublicAgendaResponse(AgendaFrameResponse frame, List<Block> blocks, List<Day> days) {

    public static final String INTENTION = "INTENTION";
    public static final String BREAK = "BREAK";

    public record Block(OffsetDateTime start, int durationMinutes, String type) {}

    /**
     * O horario que vale de fato no dia (agenda-do-profissional): a loja ∩ a agenda do profissional, de
     * hoje ate o horizonte do agendamento. Sem horario nenhum configurado: {@code closed=false} sem
     * {@code opens}/{@code closes} (qualquer hora).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Day(LocalDate date, boolean closed, LocalTime opens, LocalTime closes,
                      @JsonProperty("store_open") boolean storeOpen,
                      @JsonProperty("agenda_released") boolean agendaReleased,
                      // DEC-461: folga = dia fechado na semana dele (closed=true); falso hoje com a loja aberta (DEC-456)
                      @JsonProperty("day_off") boolean dayOff) {}

    /*
     * agenda-publica-dias-liberados (24/10): por que o dia esta fechado. {@code store_open}: a loja abre naquele dia (ou nao
     * configurou o horario). {@code agenda_released}: o PROPRIO profissional disponibilizou a agenda no dia: semana montada e dia
     * aberto nela (abrir-dia-sem-semana: sem a semana e falso, mesmo com o dia aberto). O Client: loja nao abre = esconde o dia; loja abre e agenda nao liberada = mostra "Solicitar agendamento";
     * os dois verdadeiros = agenda direto (closed=false).
     */
}
