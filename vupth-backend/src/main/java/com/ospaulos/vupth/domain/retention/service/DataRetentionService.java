package com.ospaulos.vupth.domain.retention.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;

/**
 * Prazos de retencao pela LGPD (retencao-lgpd-apagar-por-prazo; DEC-215, 216, 217, 221). A proposta do Backend foi
 * liberada pelo André em 16/11; os 7 anos e a base legal seguem como estao ate o advogado revisar (DEC-217).
 * <ul>
 *   <li><b>Auditoria do Painel</b> ({@code admin_audit}): apagada {@value #AUDIT_RETENTION_MONTHS} meses depois (DEC-221).
 *       Os registros de acesso ({@code access_log}) ja tinham os mesmos 6 meses.</li>
 *   <li><b>Atendimento</b> com mais de {@value #ATTENDANCE_RETENTION_YEARS} anos: anonimizado por UPDATE (DEC-216) — o nome do
 *       convidado vira texto aleatorio. A linha e as chaves ficam, para as outras duas partes (DEC-214). A conta
 *       apagada ja sai anonimizada na hora, pelo {@code DeleteAccountUseCase}.</li>
 *   <li><b>Excecao por pendencia:</b> atendimento com pagamento em aberto, ou de cliente com multa pendente, espera
 *       fechar antes de ser anonimizado.</li>
 * </ul>
 * Idempotente: roda todo dia e nao toca no que ja saiu.
 */
@Slf4j
@Service
public class DataRetentionService {

    public static final int AUDIT_RETENTION_MONTHS = 6;
    public static final int ATTENDANCE_RETENTION_YEARS = 7;

    /** Texto aleatorio, parecido com um ID, igual ao da exclusao de conta (DEC-219): sem tabela de correspondencia. */
    static final String ANONYMIZE_ATTENDANCES = """
            UPDATE attendance a
               SET guest_name = substr(md5(random()::text || clock_timestamp()::text), 1, 12),
                   guest_phone = NULL
             WHERE a.guest_name IS NOT NULL
               AND a.created_at < ?
               AND a.guest_name !~ '^[0-9a-f]{12}$'
               AND (a.payment_status IS NULL OR a.payment_status NOT IN ('PENDING', 'AWAITING_CONFIRMATION'))
               AND (a.client_id IS NULL OR NOT EXISTS (
                        SELECT 1 FROM penalty_payment p WHERE p.client_id = a.client_id AND p.status = 'PENDING'))
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public DataRetentionService(JdbcTemplate jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    public DataRetentionService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Resultado de um ciclo: linhas da Auditoria apagadas e atendimentos anonimizados. */
    public record Purged(int auditRows, int attendances) {
    }

    @Transactional
    public Purged applyRetention() {
        OffsetDateTime auditCutoff = OffsetDateTime.now(clock).minusMonths(AUDIT_RETENTION_MONTHS);
        int audit = jdbc.update("DELETE FROM admin_audit WHERE created_at < ?", Timestamp.from(auditCutoff.toInstant()));

        OffsetDateTime attendanceCutoff = OffsetDateTime.now(clock).minusYears(ATTENDANCE_RETENTION_YEARS);
        int attendances = jdbc.update(ANONYMIZE_ATTENDANCES, Timestamp.from(attendanceCutoff.toInstant()));

        if (audit > 0 || attendances > 0) {
            log.info("[Retencao] prazos LGPD — {} registro(s) da Auditoria apagados e {} atendimento(s) anonimizados", audit, attendances);
        }
        return new Purged(audit, attendances);
    }
}
