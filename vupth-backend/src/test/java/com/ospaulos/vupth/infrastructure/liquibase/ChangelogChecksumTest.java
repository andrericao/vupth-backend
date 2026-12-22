package com.ospaulos.vupth.infrastructure.liquibase;

import liquibase.ChecksumVersion;
import liquibase.Scope;
import liquibase.changelog.ChangeLogParameters;
import liquibase.changelog.ChangeSet;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.parser.ChangeLogParser;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.ResourceAccessor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Trava os checksums das migrações (DEC-453, Liquibase 5).
 *
 * <p>O banco do staging e o da produção guardam, na {@code databasechangelog}, o checksum de cada
 * changeset já aplicado. Se uma versão nova do Liquibase calcular outro valor para o mesmo
 * changeset, o boot falha com "checksum changed" (ou, pior, roda de novo um changeset com
 * {@code runOnChange}). Este teste recalcula o checksum (versão 9, a gravada hoje) de todos os
 * changesets e compara com o arquivo {@code liquibase/checksums-v9.txt}, gerado no Liquibase 4.33.
 *
 * <p>Changeset novo: rode com {@code -Dliquibase.checksums.gravar=true} para regravar o arquivo e
 * confira no diff que só entraram linhas novas — linha existente que muda é migração editada.
 */
class ChangelogChecksumTest {

    private static final String MASTER = "liquibase/changelog/changelog-master.yaml";
    private static final Path SNAPSHOT = Path.of("src/test/resources/liquibase/checksums-v9.txt");

    @Test
    void checksumsDasMigracoesNaoMudam() throws Exception {
        List<String> atual = calcular();
        assertFalse(atual.isEmpty(), "nenhum changeset lido de " + MASTER);

        if (Boolean.getBoolean("liquibase.checksums.gravar")) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.write(SNAPSHOT, atual, StandardCharsets.UTF_8);
        }

        List<String> esperado = Files.readAllLines(SNAPSHOT, StandardCharsets.UTF_8);
        assertEquals(String.join("\n", esperado), String.join("\n", atual),
                "checksum de migração mudou (versão do Liquibase ou changeset editado)");
    }

    private static List<String> calcular() throws Exception {
        AtomicReference<List<String>> out = new AtomicReference<>();
        ResourceAccessor ra = new ClassLoaderResourceAccessor();
        Scope.child(Map.of(Scope.Attr.resourceAccessor.name(), ra), () -> {
            ChangeLogParser parser = ChangeLogParserFactory.getInstance().getParser(MASTER, ra);
            DatabaseChangeLog log = parser.parse(MASTER, new ChangeLogParameters(), ra);
            List<String> linhas = new ArrayList<>();
            for (ChangeSet cs : log.getChangeSets()) {
                linhas.add(cs.getFilePath() + "::" + cs.getId() + "::" + cs.getAuthor()
                        + " = " + cs.generateCheckSum(ChecksumVersion.V9));
            }
            out.set(linhas);
        });
        return out.get();
    }
}
