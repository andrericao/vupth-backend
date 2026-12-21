package com.ospaulos.vupth.domain.attendance.startcode;

/**
 * codigo-de-inicio (DEC-303): o inicio do atendimento recusado pelo codigo. HTTP 422 com o {@link #code()}:
 * {@code START_CODE_INVALID} (codigo errado; a mensagem diz quantas tentativas restam), {@code START_CODE_LOCKED} (errou
 * {@value StartCodeService#MAX_ATTEMPTS} vezes: so o "Iniciar sem codigo") ou {@code START_CODE_REQUIRED} (nem codigo, nem a escolha de iniciar sem ele).
 */
public class StartCodeException extends RuntimeException {

    private final String code;

    public StartCodeException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
