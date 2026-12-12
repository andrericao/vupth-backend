package com.ospaulos.vupth.domain.debt.model;

/**
 * OPEN conta no saldo; SETTLED quitada; WAIVED perdoada. So o abatimento (DEC-343) usa PENDING (a cobranca do Asaas ja saiu com o split
 * menor, mas ainda nao foi paga: nao conta no saldo) e CANCELED (a cobranca foi cancelada ou estornada: nada foi abatido).
 */
public enum DebtStatus {
    OPEN,
    SETTLED,
    WAIVED,
    PENDING,
    CANCELED
}
