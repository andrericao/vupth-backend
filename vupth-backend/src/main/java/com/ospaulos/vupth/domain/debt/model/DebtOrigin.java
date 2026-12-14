package com.ospaulos.vupth.domain.debt.model;

/**
 * De onde veio a linha da divida: o Recebi por fora do app (cartao fisico, dinheiro, nota) ou o abatimento automatico num servico pago
 * pelo Asaas (abatimento-da-divida, DEC-343), que entra com o valor negativo.
 */
public enum DebtOrigin {
    PAID_OUTSIDE,
    ABATEMENT
}
