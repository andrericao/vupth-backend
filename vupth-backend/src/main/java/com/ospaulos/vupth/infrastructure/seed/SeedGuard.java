package com.ospaulos.vupth.infrastructure.seed;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Trava de semente na producao (sementes-na-producao, BAK-1). Os changesets de semente levam {@code context: "!prod"} e a producao
 * sobe com {@code spring.liquibase.contexts=prod}; mesmo assim, se o banco de producao foi criado por outro perfil, as
 * linhas ficam no {@code databasechangelog}. Na partida conta essas linhas e grita no log. Com
 * {@code vupth.seed-guard.strict=true} recusa a partida (so ligar depois de limpar a producao).
 */
@Slf4j
@Component
@Profile("prod")
public class SeedGuard {

    static final String COUNT_SQL =
            "SELECT COUNT(*) FROM databasechangelog WHERE author = 'vupth-seed' OR id LIKE 'seed-%' OR id LIKE '012-%seed%'";

    private final JdbcTemplate jdbc;
    private final boolean strict;

    public SeedGuard(JdbcTemplate jdbc, @Value("${vupth.seed-guard.strict:false}") boolean strict) {
        this.jdbc = jdbc;
        this.strict = strict;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onBoot() {
        check();
    }

    /** Devolve quantas linhas de semente o banco tem; em modo estrito, falha se houver alguma. */
    public int check() {
        Integer n = jdbc.queryForObject(COUNT_SQL, Integer.class);
        int count = n == null ? 0 : n;
        if (count > 0) {
            log.error("[SEED] {} changeset(s) de semente no databasechangelog da PRODUCAO: limpar o banco (ops/limpar-lojas-teste)", count);
            if (strict) {
                throw new IllegalStateException("Semente na producao: " + count + " changeset(s)");
            }
        }
        return count;
    }
}
