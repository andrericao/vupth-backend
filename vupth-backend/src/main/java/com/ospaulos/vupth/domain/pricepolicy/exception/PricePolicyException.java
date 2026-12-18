package com.ospaulos.vupth.domain.pricepolicy.exception;

import lombok.Getter;

/**
 * politica-de-preco-com-ciencia: {@code PRICE_POLICY_NOT_FOUND} (404) e {@code PRICE_POLICY_NOTHING_TO_ACK} (409), a ciencia de uma
 * versao que nao existe ou que nao e dele. O bloqueio por falta de ciencia saiu (DEC-414).
 */
@Getter
public class PricePolicyException extends RuntimeException {

    private final String code;
    private final int status;

    private PricePolicyException(String code, int status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public static PricePolicyException notFound() {
        return new PricePolicyException("PRICE_POLICY_NOT_FOUND", 404, "Política de preços não encontrada.");
    }

    public static PricePolicyException nothingToAck() {
        return new PricePolicyException("PRICE_POLICY_NOTHING_TO_ACK", 409,
                "Não há ciência pendente desta versão da política de preços para você.");
    }
}
