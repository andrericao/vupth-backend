package com.ospaulos.vupth.api.professional.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;

import java.util.UUID;

/**
 * Retorno do cadastro simplificado de profissional.
 * The {@code id} is fixed and permanent — it never changes, even if specialty,
 * photo or display name are updated later.
 */
public record ProfessionalQuickCreateResponse(

        UUID id,
        String name,
        String specialty,
        String nickname,

        @JsonProperty("establishment_id")
        UUID establishmentId,

        @JsonProperty("establishment_name")
        String establishmentName,

        @JsonProperty("is_available")
        Boolean isAvailable,

        @JsonProperty("work_status")
        ProfessionalStatus workStatus,

        // S1 fatia 3 — "fechar fila": false = fila fechada p/ novos clientes (drenagem)
        @JsonProperty("accepting_new")
        Boolean acceptingNew,

        // D9 (25/09): QUEUE ou AGENDA_ONLY
        @JsonProperty("operation_mode")
        com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,

        String message,

        // Contato exposto ao cliente (PATCH /professional/me); null = nao expoe
        @JsonProperty("contact_phone")
        String contactPhone,

        // Interruptor "expor a posicao na fila" (decisao de 05/09); null onde nao foi lido
        @JsonProperty("show_position")
        Boolean showPosition,

        // desativar-conta (S42): ACTIVE | DEACTIVATED da loja onde trabalha; null sem loja ou onde nao foi lido
        @JsonProperty("establishment_status")
        String establishmentStatus,

        // nota-no-professional-me: mesma nota do professionals-with-queue (media com 2 casas, null sem votos);
        // so o GET /professional/me preenche (rating_count 0 sem votos); null nas demais respostas
        @JsonProperty("rating_average")
        Double ratingAverage,

        @JsonProperty("rating_count")
        Long ratingCount,
        // cpf-do-profissional-opcional (DEC-164): CPF MASCARADO (***.456.789-**), so no GET /professional/me; null sem CPF
        String cpf,

        // DEC-405: Instagram que o cliente ve; so o GET e o PATCH /professional/me preenchem; null = nao mostra
        String instagram,

        // PAR-19: a hora em que o expediente de agora fecha; so o GET /professional/me preenche; null se Fora ou sem hora
        @JsonProperty("closes_today")
        java.time.LocalTime closesToday
) {
    public ProfessionalQuickCreateResponse(
            UUID id, String name, String specialty, String nickname, UUID establishmentId,
            String establishmentName, Boolean isAvailable, ProfessionalStatus workStatus,
            Boolean acceptingNew,
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,
            String message, String contactPhone, Boolean showPosition, String establishmentStatus,
            Double ratingAverage, Long ratingCount, String cpf) {
        this(id, name, specialty, nickname, establishmentId, establishmentName, isAvailable,
                workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, ratingAverage, ratingCount, cpf, null, null);
    }

    public ProfessionalQuickCreateResponse(
            UUID id, String name, String specialty, String nickname, UUID establishmentId,
            String establishmentName, Boolean isAvailable, ProfessionalStatus workStatus,
            Boolean acceptingNew,
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,
            String message, String contactPhone, Boolean showPosition, String establishmentStatus,
            Double ratingAverage, Long ratingCount) {
        this(id, name, specialty, nickname, establishmentId, establishmentName, isAvailable,
                workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, ratingAverage, ratingCount, null);
    }

    public ProfessionalQuickCreateResponse withCpf(String maskedCpf) {
        return new ProfessionalQuickCreateResponse(id, name, specialty, nickname, establishmentId, establishmentName,
                isAvailable, workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, ratingAverage, ratingCount, maskedCpf, instagram, closesToday);
    }

    public ProfessionalQuickCreateResponse withInstagram(String professionalInstagram) {
        return new ProfessionalQuickCreateResponse(id, name, specialty, nickname, establishmentId, establishmentName,
                isAvailable, workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, ratingAverage, ratingCount, cpf, professionalInstagram, closesToday);
    }

    public ProfessionalQuickCreateResponse withClosesToday(java.time.LocalTime closing) {
        return new ProfessionalQuickCreateResponse(id, name, specialty, nickname, establishmentId, establishmentName,
                isAvailable, workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, ratingAverage, ratingCount, cpf, instagram, closing);
    }

    public ProfessionalQuickCreateResponse(
            UUID id, String name, String specialty, String nickname, UUID establishmentId,
            String establishmentName, Boolean isAvailable, ProfessionalStatus workStatus,
            Boolean acceptingNew,
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,
            String message, String contactPhone, Boolean showPosition, String establishmentStatus) {
        this(id, name, specialty, nickname, establishmentId, establishmentName, isAvailable,
                workStatus, acceptingNew, operationMode, message, contactPhone, showPosition,
                establishmentStatus, null, null);
    }

    public ProfessionalQuickCreateResponse(
            UUID id, String name, String specialty, String nickname, UUID establishmentId,
            String establishmentName, Boolean isAvailable, ProfessionalStatus workStatus,
            Boolean acceptingNew,
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,
            String message, String contactPhone, Boolean showPosition) {
        this(id, name, specialty, nickname, establishmentId, establishmentName, isAvailable,
                workStatus, acceptingNew, operationMode, message, contactPhone, showPosition, null);
    }

    public ProfessionalQuickCreateResponse(
            UUID id, String name, String specialty, String nickname, UUID establishmentId,
            String establishmentName, Boolean isAvailable, ProfessionalStatus workStatus,
            Boolean acceptingNew,
            com.ospaulos.vupth.domain.professional.valueObject.OperationMode operationMode,
            String message) {
        this(id, name, specialty, nickname, establishmentId, establishmentName, isAvailable,
                workStatus, acceptingNew, operationMode, message, null, null, null);
    }

    public static ProfessionalQuickCreateResponse fromEntity(Professional p) {
        return new ProfessionalQuickCreateResponse(
                p.getId(),
                p.getBaseUser().getFirstName(),
                p.getSpecialty(),
                p.getBaseUser().getNickname(),
                p.getEstablishment() != null ? p.getEstablishment().getId() : null,
                p.getEstablishment() != null ? p.getEstablishment().getName() : null,
                p.getIsAvailable(),
                p.getWorkStatus(),
                p.getAcceptingNew(),
                p.getOperationMode(),
                "Professional created! Your ID is permanent. Fill in the rest whenever you want."
        );
    }
}
