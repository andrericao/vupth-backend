package com.ospaulos.vupth.domain.terms.service;

import com.ospaulos.vupth.domain.terms.exception.TermsVersionOutdatedException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * leitura-dos-termos (DEC-323 a 325): quem leu qual versao dos termos e quando (tabela {@code user_terms_reading}, 091). O texto
 * mora no app; o Backend so guarda a leitura. Vale para qualquer mudanca dos termos e para todos (cliente, dono e profissional): a
 * pessoa precisa ler quando a versao exigida ({@code vupth.terms.required-version}, trocada por decisao do Andre) nao e a que ela
 * leu. A virada do gateway e so a primeira troca. A versao de base ({@code vupth.terms.baseline-version}) e a que todas as contas
 * de antes desta tabela aceitaram no cadastro: com a exigida igual a ela, ninguem precisa ler. Quem se cadastra ja nasce com a
 * versao exigida lida ({@link #markReadOnSignup}).
 */
@Service
public class TermsReadingService {

    private final JdbcTemplate jdbc;
    private final String requiredVersion;
    private final String baselineVersion;

    @PersistenceContext
    private EntityManager entityManager;

    public TermsReadingService(JdbcTemplate jdbc,
                               @Value("${vupth.terms.required-version:2026-11-15}") String requiredVersion,
                               @Value("${vupth.terms.baseline-version:2026-11-15}") String baselineVersion) {
        this.jdbc = jdbc;
        this.requiredVersion = requiredVersion.trim();
        this.baselineVersion = baselineVersion.trim();
    }

    /** A versao exigida, se a pessoa precisa ler agora e quando leu esta versao ({@code null} se ainda nao leu). */
    public record Status(String version, boolean required, OffsetDateTime readAt) {}

    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        OffsetDateTime readAt = readAt(userId, requiredVersion);
        boolean required = readAt == null && !requiredVersion.equals(baselineVersion);
        return new Status(requiredVersion, required, readAt);
    }

    /**
     * termos-como-pendencia (DEC-362): recusa a acao com 409 {@code TERMS_NOT_READ} se a pessoa precisa ler a versao exigida. Com a
     * exigida igual a de base, ninguem precisa ler e nada e recusado.
     */
    @Transactional(readOnly = true)
    public void assertRead(UUID userId) {
        if (userId != null && status(userId).required()) {
            throw new com.ospaulos.vupth.domain.terms.exception.TermsNotReadException(requiredVersion);
        }
    }

    /** O "Li": grava a versao e a data uma vez; ler de novo a mesma versao nao muda a data. */
    @Transactional
    public Status read(UUID userId, String version) {
        if (version == null || !requiredVersion.equals(version.trim())) {
            throw new TermsVersionOutdatedException(requiredVersion);
        }
        insert(userId);
        return status(userId);
    }

    /** O cadastro do cliente ja traz o aceite dos termos: a conta nasce com a versao atual lida (DEC-324). */
    @Transactional
    public void markReadOnSignup(UUID userId) {
        if (entityManager != null) {
            entityManager.flush(); // o usuario acabou de ser salvo pelo JPA; a FK precisa da linha no banco
        }
        insert(userId);
    }

    /**
     * rota-de-teste-dos-termos (DEC-350): apaga todas as leituras de uma conta, para o Maestro ver de novo a leitura obrigatoria.
     * So a rota de teste do staging chama. Devolve quantas linhas sairam.
     */
    @Transactional
    public int clearReadings(UUID userId) {
        return jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", userId);
    }

    private void insert(UUID userId) {
        jdbc.update("""
                INSERT INTO user_terms_reading (user_id, version, read_at) VALUES (?, ?, ?)
                ON CONFLICT (user_id, version) DO NOTHING
                """, userId, requiredVersion, Timestamp.from(OffsetDateTime.now().toInstant()));
    }

    /** Quando cada pessoa leu a versao exigida (DEC-327: o prazo do CPF conta dai); quem nao leu fica fora do mapa. */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, OffsetDateTime> readAtOfRequired(java.util.Collection<UUID> userIds) {
        java.util.Map<UUID, OffsetDateTime> out = new java.util.HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return out;
        }
        UUID[] ids = userIds.stream().filter(java.util.Objects::nonNull).distinct().toArray(UUID[]::new);
        jdbc.query(con -> {
            var ps = con.prepareStatement("SELECT user_id, read_at FROM user_terms_reading WHERE version = ? AND user_id = ANY (?)");
            ps.setString(1, requiredVersion);
            ps.setArray(2, con.createArrayOf("uuid", ids));
            return ps;
        }, rs -> {
            out.put(rs.getObject("user_id", UUID.class), rs.getTimestamp("read_at").toInstant().atOffset(ZoneOffset.UTC));
        });
        return out;
    }

    private OffsetDateTime readAt(UUID userId, String version) {
        List<Timestamp> rows = jdbc.queryForList(
                "SELECT read_at FROM user_terms_reading WHERE user_id = ? AND version = ?", Timestamp.class, userId, version);
        return rows.isEmpty() ? null : rows.get(0).toInstant().atOffset(ZoneOffset.UTC);
    }
}
