package com.ospaulos.vupth.infrastructure.admin;

import com.ospaulos.vupth.domain.admin.model.AdminPermission;
import com.ospaulos.vupth.domain.admin.model.AdminPermissionGrant;
import com.ospaulos.vupth.domain.admin.model.AdminTotp;
import com.ospaulos.vupth.domain.admin.repository.AdminPermissionRepository;
import com.ospaulos.vupth.domain.admin.repository.AdminTotpRepository;
import com.ospaulos.vupth.domain.admin.service.AdminTotpService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * conta-de-teste-so-na-dev (DEC-340): um admin de teste, com senha e segundo fator, para o Painel conferir as telas no
 * navegador. Trava como a do ASAAS_REAL_TEST: so existe com {@code vupth.test-admin.allowed=true}, linha que so o
 * {@code application-staging.properties} tem; na producao nada acontece, com qualquer variavel.
 * <ul>
 *   <li>E-mail ficticio (dominio reservado {@code example.com}), sem dado real.</li>
 *   <li>Senha ({@code TEST_ADMIN_PASSWORD}) e segredo do 2o fator ({@code TEST_ADMIN_TOTP_SECRET}, Base32) so por
 *       variavel do Render; nunca no repositorio nem no docs. Sem as duas, nada acontece.</li>
 *   <li>Convidado: so as permissoes de {@code vupth.test-admin.permissions} (padrao FINANCE: Saldo e Dividas). Lista
 *       vazia ou invalida recusa (sem permissao o admin seria o dono e abriria tudo).</li>
 *   <li>Dono (DEC-468): so com a palavra {@code OWNER}, sozinha na lista. A conta fica sem nenhuma permissao listada,
 *       que e o dono do painel: abre todas as areas, inclusive Acessos. O {@code application-staging.properties} pede
 *       isso; a producao nunca chega aqui (sem a trava).</li>
 *   <li>A cada partida a senha, o segredo e as permissoes voltam ao que as variaveis dizem (trocar = mudar a variavel
 *       e reiniciar).</li>
 * </ul>
 */
@Slf4j
@Component
public class TestAdminSeeder {

    private final UserRepository users;
    private final AdminTotpRepository totps;
    private final AdminPermissionRepository permissions;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final boolean allowed;
    private final String email;
    private final String password;
    private final String totpSecret;
    private final String permissionList;

    public TestAdminSeeder(UserRepository users, AdminTotpRepository totps, AdminPermissionRepository permissions,
                           PasswordEncoder encoder, JdbcTemplate jdbc,
                           @Value("${vupth.test-admin.allowed:false}") boolean allowed,
                           @Value("${vupth.test-admin.email:painel-teste@example.com}") String email,
                           @Value("${TEST_ADMIN_PASSWORD:}") String password,
                           @Value("${TEST_ADMIN_TOTP_SECRET:}") String totpSecret,
                           @Value("${vupth.test-admin.permissions:FINANCE}") String permissionList) {
        this.users = users;
        this.totps = totps;
        this.permissions = permissions;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.allowed = allowed;
        this.email = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        this.password = password == null ? "" : password;
        this.totpSecret = totpSecret == null ? "" : totpSecret.trim().replace(" ", "").toUpperCase(Locale.ROOT);
        this.permissionList = permissionList;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void onBoot() {
        try {
            seed();
        } catch (IllegalStateException | IllegalArgumentException e) {
            // configuracao errada nao derruba o staging: so nao cria a conta
            log.error("[TestAdmin] conta de teste nao criada: {}", e.getMessage());
        }
    }

    /** Cria ou acerta a conta de teste; devolve o id, ou nulo quando nada foi feito. */
    @Transactional
    public UUID seed() {
        boolean configured = !password.isBlank() || !totpSecret.isBlank();
        if (!allowed) {
            if (configured) {
                log.warn("[TestAdmin] TEST_ADMIN_* ignorado: a conta de teste so existe no staging");
            }
            return null;
        }
        if (password.isBlank() || totpSecret.isBlank()) {
            log.info("[TestAdmin] sem TEST_ADMIN_PASSWORD e TEST_ADMIN_TOTP_SECRET: conta de teste nao criada");
            return null;
        }
        if (!email.endsWith("@example.com")) {
            throw new IllegalStateException("A conta de teste usa e-mail ficticio (@example.com)");
        }
        if (!com.ospaulos.vupth.api.user.policy.PasswordPolicy.fitsBcrypt(password)) {
            throw new IllegalStateException("TEST_ADMIN_PASSWORD passa de 72 bytes");
        }
        if (AdminTotpService.fromBase32(totpSecret).length < 10) {
            throw new IllegalStateException("TEST_ADMIN_TOTP_SECRET precisa ser Base32 com pelo menos 16 letras");
        }
        Set<AdminPermission> granted = parsePermissions(permissionList);

        BaseUser user = users.findByEmail(email).orElseGet(() -> new BaseUser(email));
        user.setFirstName("Painel");
        user.setLastName("Teste");
        user.setPassword(encoder.encode(password));
        user.addRole(RoleType.ADMIN);
        user = users.save(user);
        UUID id = user.getId();

        AdminTotp totp = totps.findById(id).orElseGet(() -> {
            AdminTotp created = new AdminTotp();
            created.setUserId(id);
            created.setCreatedAt(OffsetDateTime.now());
            return created;
        });
        totp.setSecret(totpSecret);
        totp.setEnabled(true);
        totp.setFailedAttempts(0);
        totp.setLockedUntil(null);
        totps.save(totp);

        jdbc.update("DELETE FROM admin_permission WHERE user_id = ?", id);
        for (AdminPermission p : granted) {
            AdminPermissionGrant g = new AdminPermissionGrant();
            g.setId(UUID.randomUUID());
            g.setUserId(id);
            g.setPermission(p);
            permissions.save(g);
        }
        log.info("[TestAdmin] conta de teste pronta no staging: {} com {}", email, granted);
        return id;
    }

    /** A palavra que faz da conta de teste o dono do painel (DEC-468): nenhuma permissao listada. */
    static final String OWNER = "OWNER";

    /** As permissoes da conta; vazia so com {@link #OWNER} sozinho (vazia = dono). */
    static Set<AdminPermission> parsePermissions(String list) {
        Set<AdminPermission> out = EnumSet.noneOf(AdminPermission.class);
        if (list != null && list.trim().equalsIgnoreCase(OWNER)) {
            return out;
        }
        if (list != null) {
            Arrays.stream(list.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(s -> out.add(AdminPermission.valueOf(s.toUpperCase(Locale.ROOT))));
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("A conta de teste precisa de ao menos uma permissao (sem nenhuma seria o dono)");
        }
        return out;
    }
}
