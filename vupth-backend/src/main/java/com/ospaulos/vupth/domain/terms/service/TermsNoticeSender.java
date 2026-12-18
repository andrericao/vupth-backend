package com.ospaulos.vupth.domain.terms.service;

import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

/**
 * email-dos-termos (DEC-354, DEC-325): quando a versao exigida dos termos muda, cada conta ativa que ainda nao leu a versao nova
 * recebe o e-mail aprovado pelo Andre, <b>uma vez por versao</b> (tabela {@code user_terms_notice}, 092) e no maximo
 * {@value #DEFAULT_DAILY_CAP} por dia (dia de Brasilia). Com a exigida igual a de base ninguem precisa ler e nada sai. Falha de um nao impede
 * os outros: a linha so fica gravada para quem o envio deu certo, e o resto sai no proximo ciclo.
 */
@Slf4j
@Service
public class TermsNoticeSender {

    static final int DEFAULT_DAILY_CAP = 200;
    static final String SUBJECT = "[VUPTH] Atualizamos os Termos de Uso e a Política de Privacidade";
    /** Texto aprovado pelo Andre (DEC-354, 12/12). Nao mudar sem decisao dele. */
    static final String BODY = "Atualizamos os Termos de Uso e a Política de Privacidade. "
            + "Para continuar usando o VUPTH, abra o app e leia a versão nova.";

    private final JdbcTemplate jdbc;
    private final EmailSender email;
    private final String requiredVersion;
    private final String baselineVersion;
    private final int dailyCap;

    public TermsNoticeSender(JdbcTemplate jdbc, EmailSender email,
                             @Value("${vupth.terms.required-version:2026-11-15}") String requiredVersion,
                             @Value("${vupth.terms.baseline-version:2026-11-15}") String baselineVersion,
                             @Value("${vupth.terms.notice-daily-cap:200}") int dailyCap) {
        this.jdbc = jdbc;
        this.email = email;
        this.requiredVersion = requiredVersion.trim();
        this.baselineVersion = baselineVersion.trim();
        this.dailyCap = dailyCap;
    }

    public int sendDue() {
        return sendDue(ZonedDateTime.now(BusinessClock.zone()));
    }

    /** Devolve quantos e-mails sairam neste ciclo (0 sem versao nova ou com o teto do dia cheio). */
    public int sendDue(ZonedDateTime now) {
        if (requiredVersion.equals(baselineVersion)) {
            return 0;
        }
        ZonedDateTime dayStart = now.withZoneSameInstant(BusinessClock.zone()).toLocalDate().atStartOfDay(BusinessClock.zone());
        Integer today = jdbc.queryForObject(
                "SELECT count(*) FROM user_terms_notice WHERE version = ? AND notified_at >= ?",
                Integer.class, requiredVersion, Timestamp.from(dayStart.toInstant()));
        int room = dailyCap - (today == null ? 0 : today);
        if (room <= 0) {
            return 0;
        }
        List<Pending> pending = jdbc.query("""
                SELECT u.id, u.email FROM base_user u
                WHERE u.is_active = TRUE AND u.deleted_at IS NULL AND u.email IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM user_terms_reading r WHERE r.user_id = u.id AND r.version = ?)
                  AND NOT EXISTS (SELECT 1 FROM user_terms_notice n WHERE n.user_id = u.id AND n.version = ?)
                ORDER BY u.created_at, u.id
                LIMIT ?
                """, (rs, i) -> new Pending(rs.getObject("id", UUID.class), rs.getString("email")),
                requiredVersion, requiredVersion, room);
        int sent = 0;
        for (Pending p : pending) {
            try {
                email.send(p.email(), SUBJECT, BODY);
                jdbc.update("""
                        INSERT INTO user_terms_notice (user_id, version, notified_at) VALUES (?, ?, ?)
                        ON CONFLICT (user_id, version) DO NOTHING
                        """, p.id(), requiredVersion, Timestamp.from(now.toInstant()));
                sent++;
            } catch (RuntimeException e) {
                log.warn("[Termos] e-mail da versao {} nao enviado ao user {}: {}", requiredVersion, p.id(), e.toString());
            }
        }
        if (sent > 0) {
            log.info("[Termos] e-mail da versao {} enviado a {} contas ({} de {} hoje)", requiredVersion, sent,
                    dailyCap - room + sent, dailyCap);
        }
        return sent;
    }

    private record Pending(UUID id, String email) {}
}
