package com.ospaulos.vupth.domain.terms.service;

import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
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
 * aceite-dos-termos-da-virada (DEC-323): quem leu qual versao dos termos e quando (tabela {@code user_terms_reading}, 091). O
 * texto mora no app; o Backend so guarda a leitura. A leitura e exigida de todos (cliente, dono e profissional, DEC-324) a partir
 * da ligacao do Asaas REAL; sem push nem e-mail aqui. O cliente novo aceita os termos no cadastro e ja nasce com a versao lida
 * ({@link #markReadOnSignup}). O CPF segue a parte, no {@code GET /payment-gateway} (DEC-273).
 */
@Service
public class TermsReadingService {

    private final JdbcTemplate jdbc;
    private final PaymentGatewayService gateway;
    private final String requiredVersion;

    @PersistenceContext
    private EntityManager entityManager;

    public TermsReadingService(JdbcTemplate jdbc, PaymentGatewayService gateway,
                               @Value("${vupth.terms.required-version:2026-11-15}") String requiredVersion) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.requiredVersion = requiredVersion;
    }

    /** A versao exigida, se a pessoa precisa ler agora e quando leu esta versao ({@code null} se ainda nao leu). */
    public record Status(String version, boolean required, OffsetDateTime readAt) {}

    @Transactional(readOnly = true)
    public Status status(UUID userId) {
        OffsetDateTime readAt = readAt(userId, requiredVersion);
        boolean required = readAt == null && gatewayTurned();
        return new Status(requiredVersion, required, readAt);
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

    private void insert(UUID userId) {
        jdbc.update("""
                INSERT INTO user_terms_reading (user_id, version, read_at) VALUES (?, ?, ?)
                ON CONFLICT (user_id, version) DO NOTHING
                """, userId, requiredVersion, Timestamp.from(OffsetDateTime.now().toInstant()));
    }

    private OffsetDateTime readAt(UUID userId, String version) {
        List<Timestamp> rows = jdbc.queryForList(
                "SELECT read_at FROM user_terms_reading WHERE user_id = ? AND version = ?", Timestamp.class, userId, version);
        return rows.isEmpty() ? null : rows.get(0).toInstant().atOffset(ZoneOffset.UTC);
    }

    /** A virada: o Asaas REAL ligado (o aviso de 7 dias aberto ou vencido). No sandbox ou desligado, ninguem precisa ler. */
    private boolean gatewayTurned() {
        return gateway.cpfLockStartsAt() != null;
    }
}
