package com.ospaulos.vupth.infrastructure.seed;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SeedGuardTest {

    private static final Path RES = Path.of("src/main/resources");

    private SeedGuard guard(Integer rows, boolean strict) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(rows);
        return new SeedGuard(jdbc, strict);
    }

    @Test
    void semSementeNaoFazNada() {
        assertEquals(0, guard(0, true).check());
        assertEquals(0, guard(null, true).check());
    }

    @Test
    void comSementeAvisaSemDerrubarOuDerrubaNoModoEstrito() {
        assertEquals(9, guard(9, false).check());
        assertThrows(IllegalStateException.class, () -> guard(9, true).check());
    }

    @Test
    void producaoSobeComOContextoProd() throws IOException {
        String props = Files.readString(RES.resolve("config/application-prod.properties"));
        assertTrue(props.contains("spring.liquibase.contexts=prod"));
    }

    @Test
    void todoChangesetDeSementeExcluiAProducao() throws IOException {
        Pattern set = Pattern.compile("(?m)^\\s*- changeSet:\\s*\\n\\s*id:\\s*(\\S+)\\s*\\n\\s*author:\\s*(\\S+)\\s*\\n(\\s*context:\\s*\"?([^\"\\n]*)\"?)?");
        try (Stream<Path> files = Files.walk(RES.resolve("liquibase"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".yaml"))::iterator) {
                Matcher m = set.matcher(Files.readString(f));
                while (m.find()) {
                    String id = m.group(1);
                    if (m.group(2).equals("vupth-seed") || id.startsWith("seed-")) {
                        assertEquals("!prod", m.group(4) == null ? null : m.group(4).trim(),
                                "changeset de semente sem context !prod: " + id + " em " + f);
                    }
                }
            }
        }
    }
}
