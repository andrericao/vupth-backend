package com.ospaulos.vupth.domain.terms.exception;

import lombok.Getter;

/**
 * termos-como-pendencia (DEC-362): a pessoa ainda nao leu a versao exigida dos termos. O app segue usavel, mas o cliente nao agenda,
 * nao pede nem entra na fila, o profissional nao vai para Trabalhando e a loja nao abre ate ler. 409 {@code TERMS_NOT_READ}.
 */
@Getter
public class TermsNotReadException extends RuntimeException {

    public static final String CODE = "TERMS_NOT_READ";

    private final String requiredVersion;

    public TermsNotReadException(String requiredVersion) {
        super("É preciso ler os termos atualizados para continuar.");
        this.requiredVersion = requiredVersion;
    }
}
