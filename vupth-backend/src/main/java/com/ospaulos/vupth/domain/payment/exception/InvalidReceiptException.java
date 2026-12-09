package com.ospaulos.vupth.domain.payment.exception;

public class InvalidReceiptException extends RuntimeException {

    public InvalidReceiptException() {
        super("O comprovante precisa ser uma foto (JPG ou PNG) ou um PDF.");
    }
}
