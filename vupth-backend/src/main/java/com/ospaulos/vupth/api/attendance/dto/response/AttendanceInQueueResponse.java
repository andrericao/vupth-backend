package com.ospaulos.vupth.api.attendance.dto.response;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public record AttendanceInQueueResponse(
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
        OffsetDateTime scheduledTime,
        Integer estimatedMinutes,
        //Integer pausedTime,
        Integer durationInMinutes,
        // Item #40 (intencao de fila): isIntent=true enquanto o atendimento ainda cede a vez (intencao
        // nao confirmada); targetTime e o horario-alvo escolhido pelo cliente (null em walk-in normal).
        // Permite ao Front-Partner distinguir intencao vs confirmado e ao Front-Client exibir o estado.
        boolean isIntent,
        OffsetDateTime targetTime,
        // Client 03/07: o horario pedido caia numa refeicao/pausa e o atendimento ficou para depois dela
        // ("voce sera atendido apos o intervalo, por volta de HH:MM" = scheduledTime). So vem true na
        // resposta de quem pediu o horario (entrada com targetTime ou reschedule).
        boolean placedAfterBreak,
        // pagamento-pix (10/10): a flag do pagamento, ao lado do status (null = fora do fluxo)
        @com.fasterxml.jackson.annotation.JsonProperty("payment_status")
        com.ospaulos.vupth.domain.payment.PaymentStatus paymentStatus,
        // cupom-ativado-em-configuracoes: o desconto do cupom; o totalValue ja vem com ele
        @com.fasterxml.jackson.annotation.JsonProperty("discount") BigDecimal discount,
        // foto-do-cliente (DEC-218/220): so o profissional da fila e o dono recebem; para os demais fica nulo e nao sai no JSON
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        @com.fasterxml.jackson.annotation.JsonProperty("client_photo_url") String clientPhotoUrl,
        // fuso-da-loja (DEC-519): o fuso da loja, pelo nome (ex.: America/Manaus)
        @com.fasterxml.jackson.annotation.JsonProperty("time_zone") String timeZone,
        // deixar-agindo (DEC-539): so sai no JSON quando o atendimento tem tempo agindo
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        @com.fasterxml.jackson.annotation.JsonProperty("processing") Processing processing
) {

    /**
     * O que a tela precisa do tempo agindo. {@code startedAt} e {@code endsAt} so enquanto age: o cronometro e a conta ate o fim, e
     * nada muda sozinho quando chega a zero. {@code stage} diz a etapa; quem ainda espera nao a tem.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Processing(
            @com.fasterxml.jackson.annotation.JsonProperty("application_minutes") int applicationMinutes,
            // a finalizacao (DEC-555); sem ela, o campo nao sai
            @com.fasterxml.jackson.annotation.JsonProperty("finishing_minutes") Integer finishingMinutes,
            @com.fasterxml.jackson.annotation.JsonProperty("started_at") OffsetDateTime startedAt,
            @com.fasterxml.jackson.annotation.JsonProperty("ends_at") OffsetDateTime endsAt,
            @com.fasterxml.jackson.annotation.JsonProperty("review_count") int reviewCount,
            @com.fasterxml.jackson.annotation.JsonProperty("stage") Stage stage,
            // DEC-567: quanto levou cada etapa ja feita, somando a segunda demao; na revisao a etapa 1 volta a ser a atual e os dois somem
            @com.fasterxml.jackson.annotation.JsonProperty("application_spent_minutes") Integer applicationSpentMinutes,
            @com.fasterxml.jackson.annotation.JsonProperty("processing_spent_minutes") Integer processingSpentMinutes
    ) {
        /** Aplicando, agindo, revisando ou finalizando (DEC-555). */
        public enum Stage { APPLYING, PROCESSING, REVIEWING, FINISHING }

        private static Stage stageOf(Attendance a) {
            if (!a.hasStarted()) {
                return null;
            }
            if (a.getStatus() == AttendanceStatus.PROCESSING) {
                return Stage.PROCESSING;
            }
            return a.getFinishingStartedAt() != null ? Stage.FINISHING
                    : a.getServiceMinutesBeforeReview() != null ? Stage.REVIEWING : Stage.APPLYING;
        }

        public static Processing of(Attendance a) {
            if (a.getApplicationMinutes() == null) {
                return null;
            }
            Stage stage = stageOf(a);
            Integer applied = stage == Stage.PROCESSING ? Integer.valueOf(a.getServiceDurationInMinutes())
                    : stage == Stage.FINISHING ? a.getServiceMinutesBeforeReview() : null;
            return new Processing(a.getApplicationMinutes(), a.getFinishingMinutes(), a.getProcessingStartedAt(),
                    a.getProcessingEndsAt(), a.getReviewCount() != null ? a.getReviewCount() : 0, stage, applied,
                    stage == Stage.FINISHING ? Integer.valueOf(a.getClosedProcessedMinutes()) : null);
        }
    }

    /** Sem tempo agindo. */
    public AttendanceInQueueResponse(UUID id, UUID establishmentId, String establishmentName, UUID professionalId,
                                     String professionalName, UUID clientId, String clientName, List<ServiceItemSummary> services,
                                     AttendanceStatus status, BigDecimal totalValue, OffsetDateTime scheduledTime,
                                     Integer estimatedMinutes, Integer durationInMinutes, boolean isIntent, OffsetDateTime targetTime,
                                     boolean placedAfterBreak, com.ospaulos.vupth.domain.payment.PaymentStatus paymentStatus,
                                     BigDecimal discount, String clientPhotoUrl, String timeZone) {
        this(id, establishmentId, establishmentName, professionalId, professionalName, clientId, clientName, services, status,
                totalValue, scheduledTime, estimatedMinutes, durationInMinutes, isIntent, targetTime, placedAfterBreak,
                paymentStatus, discount, clientPhotoUrl, timeZone, null);
    }

    /**
     * DEC-303 e 313 (pedido do Partner, 10/12): o cliente tem o app (conta propria). Sem app (convidado ou agendado pelo nome), o
     * Partner pula o codigo de inicio, e o agendado pode comecar antes da hora sem ele.
     */
    @com.fasterxml.jackson.annotation.JsonProperty("has_app")
    public boolean hasApp() {
        return clientId != null;
    }

    /** A mesma linha com a foto do cliente (so o {@code ClientPhotoService} chama, para quem pode ver). */
    public AttendanceInQueueResponse withClientPhotoUrl(String url) {
        return new AttendanceInQueueResponse(id, establishmentId, establishmentName, professionalId, professionalName,
                clientId, clientName, services, status, totalValue, scheduledTime, estimatedMinutes, durationInMinutes,
                isIntent, targetTime, placedAfterBreak, paymentStatus, discount, url, timeZone, processing);
    }

    public static AttendanceInQueueResponse fromEntity(Attendance attendance) {

        UUID clientId = attendance.getClient() != null ? attendance.getClient().getId() : null;
        String clientName = attendance.getClient() != null ? attendance.getClient().getFirstName() : attendance.getGuestName();


        return new AttendanceInQueueResponse(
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
                attendance.getScheduledTime(),
                attendance.getEstimatedTotalMinutes(),
                //attendance.getPausedTime
                attendance.getDurationInMinutes(),
                attendance.isIntent(),
                attendance.getTargetTime(),
                attendance.isPlacedAfterBreak(),
                attendance.getEffectivePaymentStatus(),
                attendance.getDiscount(),
                null,
                attendance.getEstablishment().getTimeZone(),
                Processing.of(attendance)
        );
    }

    public record ServiceItemSummary(
            UUID id,
            String customName,
            Integer estimatedMinutes
    ) {
        public static ServiceItemSummary fromEntity(ServiceItem service) {
            return new ServiceItemSummary(
                    service.getId(),
                    service.getCustomName(),
                    service.getEstimatedMinutes()
            );
        }
    }
}