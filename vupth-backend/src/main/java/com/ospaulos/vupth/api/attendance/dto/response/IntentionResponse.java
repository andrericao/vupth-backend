package com.ospaulos.vupth.api.attendance.dto.response;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.penalty.IntentionCancelPenalty;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse.ServiceItemSummary;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Resposta da intencao de atendimento (backlog #4 / status INTENTION). Alem dos dados do
 * atendimento, devolve a {@code estimatedStartTime}: a estimativa de quando o cliente seria
 * atendido, ja considerando as OUTRAS intencoes do profissional (encaixe cronologico via
 * {@code QueueUtils.assignAgendaSlot}) — sem, no entanto, reservar posicao na fila viva (Modelo A).
 * O {@code desiredTime} e o horario que o cliente pediu; {@code estimatedStartTime} e o que o
 * sistema projeta.
 */
public record IntentionResponse(
        UUID id,
        UUID establishmentId,
        String establishmentName,
        UUID professionalId,
        String professionalName,
        UUID clientId,
        String clientName,
        List<ServiceItemSummary> services,
        AttendanceStatus status,
        BigDecimal totalValue,
        Integer estimatedMinutes,
        OffsetDateTime desiredTime,
        OffsetDateTime estimatedStartTime,
        // cupom-ativado-em-configuracoes: o desconto do cupom; o totalValue ja vem com ele
        @com.fasterxml.jackson.annotation.JsonProperty("discount") BigDecimal discount,
        // tres-faltas-pagar-adiantado: o cliente tem tres ocorrencias; o profissional confirma o recebimento (antes, na hora ou depois)
        @com.fasterxml.jackson.annotation.JsonProperty("prepay_required") boolean prepayRequired,
        // agenda-pelo-profissional (DEC-299): horario marcado pelo profissional e o telefone de quem nao tem app
        @com.fasterxml.jackson.annotation.JsonProperty("booked_by_professional") boolean bookedByProfessional,
        @com.fasterxml.jackson.annotation.JsonProperty("client_phone") String clientPhone,
        // DEC-313: a tolerancia do agendado (a escolhida ou o padrao de 30 min)
        @com.fasterxml.jackson.annotation.JsonProperty("tolerance_minutes") int toleranceMinutes,
        // DEC-314: cancelar e de graca ate toleranceUntil; exitPenaltyValue e quanto custa cancelar agora
        // (0.00 sem multa), as mesmas regras e nomes da saida da fila
        OffsetDateTime toleranceUntil,
        BigDecimal exitPenaltyValue,
        // fuso-da-loja (DEC-519): o fuso da loja, pelo nome (ex.: America/Manaus)
        @com.fasterxml.jackson.annotation.JsonProperty("time_zone") String timeZone
) {
    public static IntentionResponse fromEntity(Attendance attendance, OffsetDateTime estimatedStartTime) {
        return fromEntity(attendance, estimatedStartTime, false);
    }

    /** {@code penaltyExempt}: o cliente sem atendimento finalizado (DEC-104) cancela de graca. */
    public static IntentionResponse fromEntity(Attendance attendance, OffsetDateTime estimatedStartTime,
                                               boolean penaltyExempt) {
        UUID clientId = attendance.getClient() != null ? attendance.getClient().getId() : null;
        String clientName = attendance.getClient() != null
                ? attendance.getClient().getFirstName()
                : attendance.getGuestName();

        return new IntentionResponse(
                attendance.getId(),
                attendance.getEstablishment().getId(),
                attendance.getEstablishment().getName(),
                attendance.getProfessional().getId(),
                attendance.getProfessional().getName(),
                clientId,
                clientName,
                attendance.getServiceItems().stream()
                        .map(ServiceItemSummary::fromEntity)
                        .collect(Collectors.toList()),
                attendance.getStatus(),
                attendance.getAmountDue(),
                attendance.getEstimatedTotalMinutes(),
                attendance.getDesiredTime(),
                estimatedStartTime,
                attendance.getDiscount(),
                attendance.isPrepayRequired(),
                attendance.isBookedByProfessional(),
                attendance.getGuestPhone(),
                attendance.effectiveWaitToleranceMinutes(),
                IntentionCancelPenalty.toleranceUntil(attendance),
                penaltyExempt ? new BigDecimal("0.00")
                        : IntentionCancelPenalty.amount(attendance, OffsetDateTime.now()),
                attendance.getEstablishment().getTimeZone()
        );
    }
}
