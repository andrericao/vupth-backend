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

    /** Contas @seed.dev ainda ativas + lojas de semente. As linhas do databasechangelog ficam para sempre (historico), entao nao entram. */
    static final String COUNT_SQL = """
            SELECT (SELECT count(*) FROM base_user WHERE lower(email) LIKE '%@seed.dev' AND deleted_at IS NULL)
                 + (SELECT count(*) FROM establishment WHERE id IN ('6908671e-aa13-7cfa-d99c-fea4a4102d66',
                      '6c0e76f9-631b-1f6f-21c5-ddb8b9a21972', '07c4550f-027c-510e-add7-cc35591ca385',
                      '4143d102-c041-55a1-bb53-0b6407708a9b'))""";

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
            log.error("[SEED] {} conta(s)/loja(s) de semente na PRODUCAO: limpar com ops/limpar-sementes", count);
            if (strict) {
                throw new IllegalStateException("Semente na producao: " + count + " conta(s)/loja(s)");
            }
        }
        return count;
    }
}
