package com.ospaulos.vupth.api.serviceItem.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;

import java.math.BigDecimal;
import java.util.UUID;

public record ServiceItemRequest(
        UUID establishmentId,
        ServiceItemType serviceItemType,
        String customName,
        BigDecimal price,
        Integer estimatedMinutes,

        // Total pago pelo cliente (preco + Taxas Vupth), calculado no front.
        @JsonProperty("client_price")
        BigDecimal clientPrice,

        // Se o servico usa a precificacao da plataforma (absorcao das Taxas Vupth).
        @JsonProperty("uses_platform_pricing")
        Boolean usesPlatformPricing,

        // "Voce recebe": o que o profissional recebe. Opcional ate o app enviar; com ele, o preco
        // passa pela politica de preco (PriceSplit) e o backend calcula a divisao da taxa.
        @JsonProperty("pro_receives")
        BigDecimal proReceives,

        // O valor digitado no cadastro — a base dos 6% (regra de 16/09). Vai junto com pro_receives.
        @JsonProperty("base_price")
        BigDecimal basePrice,

        // deixar-agindo (DEC-539): a aplicacao, que ocupa o profissional no comeco. Ausente = servico comum.
        @JsonProperty("application_minutes")
        Integer applicationMinutes,

        // a finalizacao, que ocupa o profissional no fim (DEC-555). Ausente ou 0 = sem finalizacao.
        @JsonProperty("finishing_minutes")
        Integer finishingMinutes
) {
    /** Sem {@code application_minutes} nem {@code finishing_minutes} (servico comum). */
    public ServiceItemRequest(UUID establishmentId, ServiceItemType serviceItemType, String customName,
                              BigDecimal price, Integer estimatedMinutes, BigDecimal clientPrice,
                              Boolean usesPlatformPricing, BigDecimal proReceives, BigDecimal basePrice) {
        this(establishmentId, serviceItemType, customName, price, estimatedMinutes, clientPrice,
                usesPlatformPricing, proReceives, basePrice, null, null);
    }

    /** Sem {@code pro_receives} (servico legado). */
    public ServiceItemRequest(UUID establishmentId, ServiceItemType serviceItemType, String customName,
                              BigDecimal price, Integer estimatedMinutes, BigDecimal clientPrice,
                              Boolean usesPlatformPricing) {
        this(establishmentId, serviceItemType, customName, price, estimatedMinutes, clientPrice,
                usesPlatformPricing, null, null, null);
    }
}
