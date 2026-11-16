package com.ospaulos.vupth.domain.support.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Prazos do Suporte pela LGPD (prazos-lgpd-suporte, Andre, 14/11; a Suporte definiu, o Backend aplica):
 * <ul>
 *   <li>mensagem do formulario ({@code support_message}): apagada {@value #MESSAGE_RETENTION_MONTHS} meses depois de criada;</li>
 *   <li>voto do artigo ({@code article_vote}): apagado {@value #VOTE_RETENTION_DAYS} dias depois do {@code voted_on}; antes, a
 *       contagem entra em {@code article_vote_total} (fica so a soma por artigo, sem o hash do IP).</li>
 * </ul>
 * Tudo numa transacao: o voto so sai se a soma dele entrou.
 */
@Slf4j
@Service
public class SupportRetentionService {

    public static final int MESSAGE_RETENTION_MONTHS = 12;
    public static final int VOTE_RETENTION_DAYS = 90;

    static final String FOLD_VOTES = """
            INSERT INTO article_vote_total (slug, up_count, down_count, last_vote_at)
            SELECT slug,
                   SUM(CASE WHEN vote = 'UP' THEN 1 ELSE 0 END),
                   SUM(CASE WHEN vote = 'DOWN' THEN 1 ELSE 0 END),
                   MAX(updated_at)
              FROM article_vote
             WHERE voted_on < ?
             GROUP BY slug
            ON CONFLICT (slug) DO UPDATE
               SET up_count = article_vote_total.up_count + EXCLUDED.up_count,
                   down_count = article_vote_total.down_count + EXCLUDED.down_count,
                   last_vote_at = GREATEST(article_vote_total.last_vote_at, EXCLUDED.last_vote_at)
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public SupportRetentionService(JdbcTemplate jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    public SupportRetentionService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Resultado de um ciclo: quantas mensagens e quantos votos sairam. */
    public record Purged(int messages, int votes) {
    }

    @Transactional
    public Purged purgeExpired() {
        LocalDate voteCutoff = LocalDate.now(clock).minusDays(VOTE_RETENTION_DAYS);
        jdbc.update(FOLD_VOTES, Date.valueOf(voteCutoff));
        int votes = jdbc.update("DELETE FROM article_vote WHERE voted_on < ?", Date.valueOf(voteCutoff));

        OffsetDateTime messageCutoff = OffsetDateTime.now(clock).minusMonths(MESSAGE_RETENTION_MONTHS);
        int messages = jdbc.update("DELETE FROM support_message WHERE created_at < ?", Timestamp.from(messageCutoff.toInstant()));

        if (votes > 0 || messages > 0) {
            log.info("[Suporte] prazos LGPD — {} mensagem(ns) e {} voto(s) apagados", messages, votes);
        }
        return new Purged(messages, votes);
    }
}
