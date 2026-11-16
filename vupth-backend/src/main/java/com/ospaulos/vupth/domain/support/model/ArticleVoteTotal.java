package com.ospaulos.vupth.domain.support.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/**
 * A contagem dos votos ja apagados de um artigo (prazos-lgpd-suporte, 14/11): o voto sai depois de 90 dias e so a soma fica.
 * Quem grava e o {@code SupportRetentionService}; o Painel le junto dos votos recentes.
 */
@Getter
@Setter
@Entity
@NoArgsConstructor
@Table(name = "article_vote_total")
public class ArticleVoteTotal {

    @Id
    @Column(name = "slug", length = 80, nullable = false)
    private String slug;

    @Column(name = "up_count", nullable = false)
    private long upCount;

    @Column(name = "down_count", nullable = false)
    private long downCount;

    @Column(name = "last_vote_at")
    private OffsetDateTime lastVoteAt;
}
