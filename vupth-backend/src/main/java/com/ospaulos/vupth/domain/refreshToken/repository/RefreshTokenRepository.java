package com.ospaulos.vupth.domain.refreshToken.repository;

import com.ospaulos.vupth.domain.refreshToken.model.RefreshToken;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository {

    RefreshToken saveRefreshToken(RefreshToken refreshToken);

    Optional<RefreshToken> findByToken(String token);

    void deleteByToken(RefreshToken token);

    void deleteOldRevokedTokens(UUID userId, OffsetDateTime limit);

    void deleteByUserId(UUID userId);

    /**
     * Apaga os tokens MORTOS de um usuario: os vencidos e os revogados ha mais tempo que o limite.
     * Substitui o {@code deleteByUserId} que rodava a cada emissao — aquele apagava tambem as
     * sessoes VIVAS dos outros aparelhos, que e o defeito que este metodo existe para nao repetir.
     */
    void deletePrunableByUserId(UUID userId, OffsetDateTime now, OffsetDateTime revokedBefore);

    int deleteExpiredAndRevokedTokens(OffsetDateTime now);

    long countActiveTokensByUserId(UUID userId, OffsetDateTime now);

    void revokeAllByUserId(UUID userId);

    int revokeByToken(String token);

    /** A pessoa saiu desta sessao? (DEC-419) A sessao apagada pela troca de senha ou de e-mail nao conta: ninguem saiu dela. */
    boolean isSessionEnded(UUID sessionId);

    /**
     * Troca de senha ou de e-mail: apaga as sessoes vivas do usuario. As de quem ja saiu ficam (a limpeza as tira em um dia), para o
     * token de acesso delas continuar recusado.
     */
    void deleteLiveSessionsByUserId(UUID userId);

    /** Encerra a sessao: revoga o que ainda estiver vivo nela. */
    int revokeBySessionId(UUID sessionId);
}
