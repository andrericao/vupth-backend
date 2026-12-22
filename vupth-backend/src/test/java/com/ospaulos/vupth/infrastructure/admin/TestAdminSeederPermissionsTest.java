package com.ospaulos.vupth.infrastructure.admin;

import com.ospaulos.vupth.domain.admin.model.AdminPermission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** As permissoes da conta de teste do staging (DEC-340 e DEC-468). */
class TestAdminSeederPermissionsTest {

    @Test
    @DisplayName("OWNER sozinho (com espaco ou minuscula) da o dono: nenhuma permissao listada")
    void ownerAlone() {
        assertThat(TestAdminSeeder.parsePermissions(" owner ")).isEmpty();
        assertThat(TestAdminSeeder.parsePermissions("OWNER")).isEmpty();
    }

    @Test
    @DisplayName("OWNER misturado com outra area e recusado; lista vazia tambem (vazia por engano seria o dono)")
    void ownerMixedOrEmptyRefuses() {
        assertThatThrownBy(() -> TestAdminSeeder.parsePermissions("OWNER,FINANCE")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TestAdminSeeder.parsePermissions(" , ")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> TestAdminSeeder.parsePermissions(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("lista comum: as areas pedidas, sem repetir")
    void guestList() {
        assertThat(TestAdminSeeder.parsePermissions("finance, CAMPAIGNS,ALERTS,finance"))
                .containsExactlyInAnyOrder(AdminPermission.FINANCE, AdminPermission.CAMPAIGNS, AdminPermission.ALERTS);
    }
}
