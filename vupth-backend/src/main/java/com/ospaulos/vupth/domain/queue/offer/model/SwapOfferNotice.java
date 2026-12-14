package com.ospaulos.vupth.domain.queue.offer.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * pedido-unico-de-troca (DEC-294): um cliente da fila diante de um pedido de troca — a onda do push que o avisa, quando
 * o push saiu, quando ele viu o pedido (sai das ondas) e quando recusou (deixa de ver o pedido).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "swap_offer_notice")
public class SwapOfferNotice {

    @Id
    private UUID id;

    @Column(name = "swap_offer_id", nullable = false)
    private UUID swapOfferId;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "attendance_id")
    private UUID attendanceId;

    @Column(name = "wave")
    private Integer wave;

    @Column(name = "pushed_at")
    private OffsetDateTime pushedAt;

    @Column(name = "seen_at")
    private OffsetDateTime seenAt;

    @Column(name = "refused_at")
    private OffsetDateTime refusedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    public SwapOfferNotice(UUID swapOfferId, UUID clientId, UUID attendanceId, OffsetDateTime createdAt) {
        this.id = UUID.randomUUID();
        this.swapOfferId = swapOfferId;
        this.clientId = clientId;
        this.attendanceId = attendanceId;
        this.createdAt = createdAt;
    }
}
