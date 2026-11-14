package com.ospaulos.vupth.domain.shared;

/** O periodo pedido passa do teto de busca ({@link SearchPeriod}): 422 {@code PERIOD_TOO_LONG}. */
public class PeriodTooLongException extends RuntimeException {

    public PeriodTooLongException(String message) {
        super(message);
    }
}
