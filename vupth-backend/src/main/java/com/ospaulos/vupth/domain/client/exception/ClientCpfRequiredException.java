package com.ospaulos.vupth.domain.client.exception;

/** cpf-do-cliente (DEC-520, 522, 523): com o Asaas ligado, sem o CPF o cliente nao entra na fila nem agenda. 409 {@code CPF_REQUIRED}. */
public class ClientCpfRequiredException extends RuntimeException {

    public static final String CODE = "CPF_REQUIRED";

    public ClientCpfRequiredException() {
        super("Informe o seu CPF para entrar na fila ou agendar.");
    }
}
