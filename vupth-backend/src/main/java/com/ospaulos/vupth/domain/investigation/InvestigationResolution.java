package com.ospaulos.vupth.domain.investigation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Uma ocorrencia que o ADMIN marcou como resolvida (DEC-416): tipo + cobranca, uma vez so. */
@Getter
@Entity
@NoArgsConstructor
@Table(name = "investigation_resolution")
public class InvestigationResolution {

    @Id
    private UUID id;

    @Column(name = "type", nullable = false, length = 40)
    private String type;

    @Column(name = "payment_id", nullable = false, length = 60)
    private String paymentId;

    @Column(name = "note", length = 300)
    private String note;

    @Column(name = "resolved_by", nullable = false)
    private UUID resolvedBy;

    @Column(name = "resolved_at", nullable = false)
    private OffsetDateTime resolvedAt;

    public InvestigationResolution(String type, String paymentId, String note, UUID resolvedBy, OffsetDateTime resolvedAt) {
        this.id = UUID.randomUUID();
        this.type = type;
        this.paymentId = paymentId;
        this.note = note;
        this.resolvedBy = resolvedBy;
        this.resolvedAt = resolvedAt;
    }
}
