package com.ospaulos.vupth.infrastructure.asaas;

import org.springframework.http.HttpStatus;

/** Falha ao falar com o Asaas (sandbox desligado, resposta de erro ou fora do ar). */
public class AsaasException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    /** O Asaas com certeza nao fez o pedido (recusou, ou nem foi chamado). Falso = nao se sabe: sem resposta, ou erro do lado dele. */
    private final boolean notDone;

    public AsaasException(HttpStatus status, String code, String message) {
        this(status, code, message, false);
    }

    public AsaasException(HttpStatus status, String code, String message, boolean notDone) {
        super(message);
        this.status = status;
        this.code = code;
        this.notDone = notDone;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public boolean isNotDone() {
        return notDone;
    }

    public String getCode() {
        return code;
    }
}
