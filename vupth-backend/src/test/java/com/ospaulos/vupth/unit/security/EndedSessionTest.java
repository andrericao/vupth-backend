package com.ospaulos.vupth.unit.security;

import com.ospaulos.vupth.api.user.dto.request.auth.LogoutRequest;
import com.ospaulos.vupth.api.user.usecase.auth.LogoutUseCase;
import com.ospaulos.vupth.domain.refreshToken.repository.RefreshTokenRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.infrastructure.security.jwt.converter.JwtAuthenticationConverter;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import com.ospaulos.vupth.infrastructure.security.jwt.token.RefreshTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** sair-encerra-o-acesso (DEC-419): a sessao do token de acesso e conferida a cada pedido, e sair a encerra. */
@ExtendWith(MockitoExtension.class)
class EndedSessionTest {

    @Mock UserRepository users;
    @Mock RefreshTokenRepository refreshTokens;
    @Mock RefreshTokenProvider refreshTokenProvider;

    private final UUID session = UUID.randomUUID();
    private BaseUser user;

    @BeforeEach
    void setUp() {
        user = new BaseUser();
        user.setId(UUID.randomUUID());
        user.setEmail("sessao@example.com");
        user.setPassword("hash");
        user.setIsActive(true);
        lenient().when(users.findById(user.getId())).thenReturn(Optional.of(user));
    }

    private Jwt token(UUID sid) {
        Jwt.Builder jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(user.getId().toString()).claim("email", user.getEmail());
        return (sid == null ? jwt : jwt.claim("sid", sid.toString())).build();
    }

    private UserDetailsImpl convert(Jwt jwt) {
        return (UserDetailsImpl) new JwtAuthenticationConverter(users, refreshTokens).convert(jwt).getPrincipal();
    }

    @Test
    @DisplayName("sessao viva: entra, e o pedido sabe qual e a sessao")
    void aliveSession() {
        when(refreshTokens.isSessionAlive(eq(session), any())).thenReturn(true);
        assertThat(convert(token(session)).getSessionId()).isEqualTo(session);
    }

    @Test
    @DisplayName("sessao encerrada: recusado (401)")
    void endedSession() {
        when(refreshTokens.isSessionAlive(eq(session), any())).thenReturn(false);
        assertThatThrownBy(() -> convert(token(session))).isInstanceOf(AuthenticationException.class);
    }

    @Test
    @DisplayName("token sem sessao (de antes desta versao, do painel ou de teste): segue como antes")
    void tokenWithoutSession() {
        assertThat(convert(token(null)).getSessionId()).isNull();
        verifyNoInteractions(refreshTokens);
    }

    @Test
    @DisplayName("sair com corpo: encerra a sessao do refresh e a do token de acesso")
    void logoutWithBody() {
        new LogoutUseCase(refreshTokenProvider).execute(new LogoutRequest("rt"), session);
        verify(refreshTokenProvider).revokeSession("rt");
        verify(refreshTokenProvider).endSession(session);
    }

    @Test
    @DisplayName("sair sem corpo: basta a sessao do token de acesso; token antigo com corpo encerra pelo refresh")
    void logoutWithOnlyOne() {
        LogoutUseCase logout = new LogoutUseCase(refreshTokenProvider);
        logout.execute(null, session);
        verify(refreshTokenProvider).endSession(session);
        logout.execute(new LogoutRequest("rt"), null);
        verify(refreshTokenProvider).revokeSession("rt");
        verifyNoMoreInteractions(refreshTokenProvider);
    }

    @Test
    @DisplayName("sem corpo e sem sessao: erro, e nao um 'saiu' que nao saiu")
    void logoutWithNothing() {
        assertThatThrownBy(() -> new LogoutUseCase(refreshTokenProvider).execute(null, null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(refreshTokenProvider);
    }
}
