package com.ospaulos.vupth.infrastructure.security.jwt.token;

import com.auth0.jwt.exceptions.JWTCreationException;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class JwtTokenProvider {

    @Value("${jwt.access-token.expiration:PT1H}")
    private Duration expirationTime;

    @Value("${jwt.admin-token.expiration:PT15M}")
    private Duration adminExpirationTime;

    @Value("${jwt.issuer:vupth-backend}")
    private String issuer;

    private final JwtEncoder jwtEncoder;

    /** A sessao a que o token de acesso pertence (DEC-419): encerrada a sessao, o token e recusado (401). */
    public static final String SESSION_CLAIM = "sid";

    public String createTokenFromUser(BaseUser user, UUID sessionId){
        return createToken(new UserDetailsImpl(user), sessionId);
    }

    public String createToken(UserDetailsImpl userDetails, UUID sessionId){
        return buildToken(userDetails, expirationTime, null, sessionId);
    }

    /**
     * O token do painel (painel-de-monitoramento, fatia 3): curto ({@code jwt.admin-token.expiration}, 15 min) e com
     * o segundo fator cumprido no {@code amr} ({@code pwd}, {@code totp}). Renova pelo {@code /admin/auth/refresh} (DEC-187).
     */
    public String createAdminToken(UserDetailsImpl userDetails){
        return buildToken(userDetails, adminExpirationTime, java.util.List.of("pwd", "totp"), null);
    }

    /**
     * O token de teste (token-de-teste-sandbox): ADMIN, 7 dias, com {@code test=true} e o {@code jti} (para revogar) e o segundo
     * fator no {@code amr} (quem o emite ja o cumpriu no login). O chamador confere {@link TestTokenPolicy#usable()}.
     */
    public String createTestToken(UserDetailsImpl userDetails, UUID jti, long generation) {
        Instant now = Instant.now();
        String roles = userDetails.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.joining(","));
        var claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(userDetails.getUserId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(TestTokenPolicy.TTL))
                .id(jti.toString())
                .claim("email", userDetails.getUsername())
                .claim("roles", roles)
                .claim("amr", java.util.List.of("pwd", "totp"))
                .claim(TestTokenPolicy.CLAIM, true)
                .claim(TestTokenPolicy.GENERATION_CLAIM, generation)
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }

    private String buildToken(UserDetailsImpl user, Duration ttl, java.util.List<String> amr, UUID sessionId){

        try{
            String roles = user.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .collect(Collectors.joining(","));

            var builder = JwtClaimsSet.builder()
                    .issuer(issuer)
                    .subject(user.getUserId().toString())
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plus(ttl))
                    .claim("email", user.getUsername())
                    .claim("roles", roles);
            if (amr != null) {
                builder.claim("amr", amr);
            }
            if (sessionId != null) {
                builder.claim(SESSION_CLAIM, sessionId.toString());
            }
            var claims = builder.build();

            var jwtToken = jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
            return jwtToken;

        }catch (JWTCreationException exception){
            throw new RuntimeException("Error while generate token", exception);
        }
    }
}
