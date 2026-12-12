package com.ospaulos.vupth.domain.payment.exception;

public class InvalidReceiptException extends RuntimeException {

    public InvalidReceiptException() {
        super("O anexo não pode ser um programa (executável) nem passar de 10 MB.");
    }
}
