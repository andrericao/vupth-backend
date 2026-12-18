package com.ospaulos.vupth.domain.terms.exception;

import lombok.Getter;

/**
 * aceite-dos-termos-da-virada (DEC-323): o app mandou o "Li" de uma versao dos termos que nao e a exigida. O app ficou velho e
 * precisa do OTA com o texto novo. 409 {@code TERMS_VERSION_OUTDATED}.
 */
@Getter
public class TermsVersionOutdatedException extends RuntimeException {

    public static final String CODE = "TERMS_VERSION_OUTDATED";

    private final String requiredVersion;

    public TermsVersionOutdatedException(String requiredVersion) {
        super("Esta versão dos termos não é a atual. Atualize o app para ler a versão " + requiredVersion + ".");
        this.requiredVersion = requiredVersion;
    }
}
