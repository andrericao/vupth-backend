package com.ospaulos.vupth.unit.testing;

import com.ospaulos.vupth.domain.testing.TestAccountService;
import com.ospaulos.vupth.web.rest.testing.AdminTestAccountController;
import com.ospaulos.vupth.web.rest.testing.TestSeedController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TestSeedGuardTest {

    @Test
    @DisplayName("semeador de teste: so liga com vupth.test-seed.enabled=true e sem valor padrao (producao nao define, a rota nao existe)")
    void onlyWhenExplicitlyEnabled() {
        for (Class<?> bean : List.of(TestSeedController.class, AdminTestAccountController.class, TestAccountService.class)) {
            assertGuarded(bean);
        }
    }

    private static void assertGuarded(Class<?> bean) {
        ConditionalOnProperty cond = bean.getAnnotation(ConditionalOnProperty.class);
        assertThat(cond).isNotNull();
        assertThat(cond.prefix()).isEqualTo("vupth.test-seed");
        assertThat(cond.name()).containsExactly("enabled");
        assertThat(cond.havingValue()).isEqualTo("true");
        assertThat(cond.matchIfMissing()).isFalse();
    }
}
