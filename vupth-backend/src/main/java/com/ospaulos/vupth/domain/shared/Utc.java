package com.ospaulos.vupth.domain.shared;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * DEC-274 (hora-em-utc): as colunas antigas sem fuso ({@code TIMESTAMP} + {@code LocalDateTime}, preenchidas pelo
 * {@code @CreationTimestamp}) guardam a hora da JVM. Aqui ela vira o instante com Z, certo em qualquer fuso da JVM (UTC na producao).
 */
public final class Utc {

    private Utc() {
    }

    public static OffsetDateTime of(LocalDateTime jvmLocal) {
        return jvmLocal == null ? null
                : jvmLocal.atZone(ZoneId.systemDefault()).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }
}
