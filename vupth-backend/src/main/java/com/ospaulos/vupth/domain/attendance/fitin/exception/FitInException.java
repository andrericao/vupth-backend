package com.ospaulos.vupth.domain.attendance.fitin.exception;

import org.springframework.http.HttpStatus;

/**
 * Recusas do pedido de encaixe (encaixe-diluido): 404 {@code FIT_IN_NOT_FOUND} (tambem para quem nao e o cliente nem o
 * profissional do pedido, DEC-141), 409 {@code FIT_IN_CLOSED} (ja decidido ou vencido), 409 {@code FIT_IN_NOT_YOUR_TURN}, 409
 * {@code FIT_IN_ONLY_TODAY}, 409 {@code FIT_IN_ALREADY_OPEN}, 422 {@code FIT_IN_INVALID} e 404 {@code FIT_IN_DISABLED} (a chave
 * {@code encaixe} do Recursos desligada para a conta, DEC-190).
 */
public class FitInException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private FitInException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }

    public String getCode() { return code; }

    public static FitInException notFound() {
        return new FitInException(HttpStatus.NOT_FOUND, "FIT_IN_NOT_FOUND", "Pedido de encaixe não encontrado.");
    }

    public static FitInException closed() {
        return new FitInException(HttpStatus.CONFLICT, "FIT_IN_CLOSED", "Este pedido de encaixe já foi decidido ou venceu.");
    }

    public static FitInException notYourTurn() {
        return new FitInException(HttpStatus.CONFLICT, "FIT_IN_NOT_YOUR_TURN", "Agora quem responde é a outra parte.");
    }

    public static FitInException onlyToday() {
        return new FitInException(HttpStatus.CONFLICT, "FIT_IN_ONLY_TODAY", "O encaixe vale só para a fila de hoje, num horário que ainda não passou.");
    }

    public static FitInException alreadyOpen() {
        return new FitInException(HttpStatus.CONFLICT, "FIT_IN_ALREADY_OPEN", "Você já tem um pedido de encaixe aberto com este profissional.");
    }

    public static FitInException disabled() {
        return new FitInException(HttpStatus.NOT_FOUND, "FIT_IN_DISABLED", "O encaixe não está disponível.");
    }

    public static FitInException invalid(String message) {
        return new FitInException(HttpStatus.UNPROCESSABLE_ENTITY, "FIT_IN_INVALID", message);
    }
}
