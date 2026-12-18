package com.ospaulos.vupth.domain.pricepolicy.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * aviso-de-preco-7-dias (DEC-414): o preco de um servico vai mudar no dia {@code appliesAt}. Aberto = nem aplicado nem cancelado; um
 * aberto por servico. {@code policyVersion} vazio = comecou porque a conta de recebimento do profissional ficou ativa.
 */
@Getter
@Entity
@NoArgsConstructor
@Table(name = "price_change_notice")
public class PriceChangeNotice {

    @Id
    private UUID id;

    @Column(name = "service_item_id", nullable = false)
    private UUID serviceItemId;

    @Column(name = "professional_id", nullable = false)
    private UUID professionalId;

    @Column(name = "policy_version")
    private Integer policyVersion;

    @Column(name = "old_price", precision = 10, scale = 2, nullable = false)
    private BigDecimal oldPrice;

    @Column(name = "new_price", precision = 10, scale = 2, nullable = false)
    private BigDecimal newPrice;

    @Column(name = "pro_receives", precision = 10, scale = 2, nullable = false)
    private BigDecimal proReceives;

    @Column(name = "notified_at", nullable = false)
    private OffsetDateTime notifiedAt;

    @Column(name = "applies_at", nullable = false)
    private OffsetDateTime appliesAt;

    @Column(name = "read_at")
    private OffsetDateTime readAt;

    @Column(name = "applied_at")
    private OffsetDateTime appliedAt;

    @Column(name = "canceled_at")
    private OffsetDateTime canceledAt;

    public PriceChangeNotice(UUID serviceItemId, UUID professionalId, Integer policyVersion, BigDecimal oldPrice, BigDecimal newPrice,
                             BigDecimal proReceives, OffsetDateTime notifiedAt, OffsetDateTime appliesAt) {
        this.id = UUID.randomUUID();
        this.serviceItemId = serviceItemId;
        this.professionalId = professionalId;
        this.policyVersion = policyVersion;
        this.oldPrice = oldPrice;
        this.newPrice = newPrice;
        this.proReceives = proReceives;
        this.notifiedAt = notifiedAt;
        this.appliesAt = appliesAt;
    }

    public void read(OffsetDateTime at) {
        if (readAt == null) {
            readAt = at;
        }
    }

    /** Entrou em vigor, com o preco que valeu de fato. */
    public void applied(BigDecimal price, BigDecimal proReceives, OffsetDateTime at) {
        this.newPrice = price;
        this.proReceives = proReceives;
        this.appliedAt = at;
    }

    public void cancel(OffsetDateTime at) {
        this.canceledAt = at;
    }
}
