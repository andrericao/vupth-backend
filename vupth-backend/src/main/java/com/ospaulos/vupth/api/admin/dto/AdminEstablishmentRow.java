package com.ospaulos.vupth.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Uma loja na lista de estabelecimentos do painel. */
public record AdminEstablishmentRow(
        @JsonProperty("id") UUID id,
        @JsonProperty("name") String name,
        @JsonProperty("status") String status,
        @JsonProperty("open_status") String openStatus,
        @JsonProperty("owner_id") UUID ownerId,
        @JsonProperty("owner_name") String ownerName,
        @JsonProperty("professionals") long professionals,
        // DEC-274 (hora-em-utc): instante com fuso explicito (…Z); o Painel converte ao mostrar
        @JsonProperty("created_at") OffsetDateTime createdAt,
        // o teste ativo da loja (DEC-106); nulos quando nao ha
        @JsonProperty("active_test_id") UUID activeTestId,
        @JsonProperty("active_test_name") String activeTestName
) {
}
