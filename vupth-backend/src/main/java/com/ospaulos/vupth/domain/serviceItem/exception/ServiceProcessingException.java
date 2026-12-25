package com.ospaulos.vupth.domain.serviceItem.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/** deixar-agindo (DEC-539): a chave desligada para a conta, ou o tempo de aplicacao que nao cabe no total. */
@Getter
public class ServiceProcessingException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private ServiceProcessingException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ServiceProcessingException disabled() {
        return new ServiceProcessingException(HttpStatus.NOT_FOUND, "PROCESSING_DISABLED",
                "O tempo agindo não está disponível para esta conta.");
    }

    public static ServiceProcessingException invalidTime() {
        return new ServiceProcessingException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_APPLICATION_TIME_INVALID",
                "A aplicação precisa ser maior que zero e, somada à finalização, menor que o tempo total do serviço.");
    }
}
