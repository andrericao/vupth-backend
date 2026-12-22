package com.ospaulos.vupth.domain.attendance.exception;

import java.time.LocalDate;

/**
 * O pedido com horario caiu num dia que nao recebe solicitacao (422):
 * <ul>
 *   <li>{@code CUT_REQUEST_DAY_RELEASED} (DEC-460): o dia esta liberado; o cliente marca direto.</li>
 *   <li>{@code CUT_REQUEST_DAY_OFF} (DEC-461): folga, o dia fechado na semana dele; salvo hoje com a loja aberta (DEC-456).</li>
 * </ul>
 */
public class CutRequestDayException extends RuntimeException {

    private final String code;

    private CutRequestDayException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static CutRequestDayException released(LocalDate day) {
        return new CutRequestDayException("CUT_REQUEST_DAY_RELEASED",
                "A agenda de " + day + " está liberada: escolha um horário e agende direto.");
    }

    public static CutRequestDayException dayOff(LocalDate day) {
        return new CutRequestDayException("CUT_REQUEST_DAY_OFF",
                "O profissional não atende em " + day + ". Escolha outro dia.");
    }

    public String getCode() {
        return code;
    }
}
