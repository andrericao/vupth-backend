package com.ospaulos.vupth.integrations.support;

import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.support.dto.response.ArticleVoteSummaryResponse;
import com.ospaulos.vupth.domain.support.service.ArticleVoteService;
import com.ospaulos.vupth.domain.support.service.SupportRetentionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * prazos-lgpd-suporte (Andre, 14/11): mensagem do Suporte sai depois de 12 meses; voto do artigo sai depois de 90 dias e a soma
 * dele fica em article_vote_total; o resumo do Painel soma os dois; rodar de novo nao conta o voto duas vezes.
 */
@SpringBootTest(classes = VupthApplication.class)
@ActiveProfiles("test")
class SupportRetentionIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired SupportRetentionService retention;
    @Autowired ArticleVoteService votes;

    private static final String VOTE = "INSERT INTO article_vote (id, slug, ip_hash, vote, voted_on, updated_at) VALUES (?, ?, ?, ?, ?, ?)";
    private static final String MESSAGE = "INSERT INTO support_message (id, name, email, profile, category, subject, message, created_at) "
            + "VALUES (?, 'Ana', 'ana@x.com', 'cliente', 'DUVIDA', 'Assunto', 'Mensagem', ?)";

    private void vote(String slug, String type, LocalDate on) {
        jdbc.update(VOTE, UUID.randomUUID(), slug, UUID.randomUUID().toString().replace("-", ""), type, Date.valueOf(on),
                Timestamp.from(on.atStartOfDay().toInstant(ZoneOffset.UTC)));
    }

    private UUID message(OffsetDateTime createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(MESSAGE, id, Timestamp.from(createdAt.toInstant()));
        return id;
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("apaga mensagem de 12+ meses e voto de 90+ dias; a soma do voto fica; o resumo soma recentes e antigos; idempotente")
    void appliesTheDeadlines() {
        String slug = "prazo-" + UUID.randomUUID().toString().substring(0, 8);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        vote(slug, "UP", today.minusDays(91));
        vote(slug, "DOWN", today.minusDays(120));
        vote(slug, "DOWN", today.minusDays(10));
        UUID oldMessage = message(OffsetDateTime.now(ZoneOffset.UTC).minusMonths(12).minusDays(1));
        UUID recentMessage = message(OffsetDateTime.now(ZoneOffset.UTC).minusMonths(11));
        try {
            SupportRetentionService.Purged first = retention.purgeExpired();
            assertThat(first.votes()).isGreaterThanOrEqualTo(2);
            assertThat(first.messages()).isGreaterThanOrEqualTo(1);

            assertThat(count("SELECT count(*) FROM support_message WHERE id = ?", oldMessage)).isZero();
            assertThat(count("SELECT count(*) FROM support_message WHERE id = ?", recentMessage)).isOne();
            assertThat(count("SELECT count(*) FROM article_vote WHERE slug = ?", slug)).as("so o voto recente fica").isOne();

            Map<String, Object> total = jdbc.queryForMap("SELECT up_count, down_count FROM article_vote_total WHERE slug = ?", slug);
            assertThat(total).containsEntry("up_count", 1L).containsEntry("down_count", 1L);

            ArticleVoteSummaryResponse summary = votes.summary().stream().filter(s -> s.slug().equals(slug)).findFirst().orElseThrow();
            assertThat(summary.up()).isEqualTo(1);
            assertThat(summary.down()).as("1 antigo + 1 recente").isEqualTo(2);
            assertThat(summary.lastVoteAt()).isNotNull();

            retention.purgeExpired();
            assertThat(jdbc.queryForMap("SELECT up_count, down_count FROM article_vote_total WHERE slug = ?", slug))
                    .as("segunda vez nao soma de novo").containsEntry("up_count", 1L).containsEntry("down_count", 1L);
        } finally {
            jdbc.update("DELETE FROM article_vote WHERE slug = ?", slug);
            jdbc.update("DELETE FROM article_vote_total WHERE slug = ?", slug);
            jdbc.update("DELETE FROM support_message WHERE id IN (?, ?)", oldMessage, recentMessage);
        }
    }
}
