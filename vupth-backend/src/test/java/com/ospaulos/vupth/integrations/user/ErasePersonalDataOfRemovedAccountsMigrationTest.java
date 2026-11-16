package com.ospaulos.vupth.integrations.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * cpf-contas-removidas (Andre, 14/11): a migracao 084 apaga o CPF, a chave Pix e os demais dados pessoais das contas removidas
 * antes da correcao (a6fce97). A conta viva nao muda; rodar de novo nao quebra.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ErasePersonalDataOfRemovedAccountsMigrationTest {

    private static final String CHANGESET = "liquibase/changelog/changesets/20-auth/084-erase-personal-data-of-removed-accounts.yaml";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    /** O SQL exatamente como esta no changeset. */
    @SuppressWarnings("unchecked")
    private static String migrationSql() throws Exception {
        try (InputStream in = new ClassPathResource(CHANGESET).getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> changeSet = (Map<String, Object>) ((List<Map<String, Object>>) root.get("databaseChangeLog")).get(0).get("changeSet");
            Map<String, Object> sql = (Map<String, Object>) ((List<Map<String, Object>>) changeSet.get("changes")).get(0).get("sql");
            return (String) sql.get("sql");
        }
    }

    private static final String DIRTY = "UPDATE base_user SET cpf = 'cifrado', pix_key_type = 'EMAIL', pix_key = 'cifrada', "
            + "pix_holder_name = 'cifrado', nickname = 'Ana', gender = 'FEMALE', profile_image_url = 'https://x/ana.png' WHERE id = ?";

    @Test
    @DisplayName("conta removida perde CPF, Pix e dados pessoais; a conta viva fica igual; repetir nao quebra")
    void erasesOnlyRemovedAccounts() throws Exception {
        UUID removed = UUID.fromString(TestUserUtils.registerAndLoginUser(mvc, mapper, faker).id());
        UUID alive = UUID.fromString(TestUserUtils.registerAndLoginUser(mvc, mapper, faker).id());
        jdbc.update(DIRTY, removed);
        jdbc.update("UPDATE base_user SET deleted_at = now(), is_active = FALSE WHERE id = ?", removed);
        jdbc.update(DIRTY, alive);
        try {
            String sql = migrationSql();
            jdbc.update(sql);

            Map<String, Object> gone = jdbc.queryForMap("SELECT cpf, pix_key_type, pix_key, pix_holder_name, phone, nickname, "
                    + "birth_date, gender, profile_image_url, deleted_at FROM base_user WHERE id = ?", removed);
            assertThat(gone).containsEntry("cpf", null).containsEntry("pix_key_type", null).containsEntry("pix_key", null)
                    .containsEntry("pix_holder_name", null).containsEntry("phone", null).containsEntry("nickname", null)
                    .containsEntry("birth_date", null).containsEntry("gender", null).containsEntry("profile_image_url", null);
            assertThat(gone.get("deleted_at")).isNotNull();

            Map<String, Object> kept = jdbc.queryForMap("SELECT cpf, pix_key, nickname FROM base_user WHERE id = ?", alive);
            assertThat(kept).containsEntry("cpf", "cifrado").containsEntry("pix_key", "cifrada").containsEntry("nickname", "Ana");

            assertThat(jdbc.update(sql)).as("idempotente: na segunda vez a conta removida ja esta limpa").isZero();
        } finally {
            // nao deixa dado "cifrado" falso nem genero no banco compartilhado: as classes seguintes carregam a entidade (CI: Gender.F no tearDown)
            jdbc.update("UPDATE base_user SET cpf = NULL, pix_key_type = NULL, pix_key = NULL, pix_holder_name = NULL, gender = NULL WHERE id IN (?, ?)",
                    removed, alive);
        }
    }
}
