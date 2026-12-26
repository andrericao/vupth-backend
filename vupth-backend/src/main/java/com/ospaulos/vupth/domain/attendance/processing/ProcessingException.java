package com.ospaulos.vupth.domain.attendance.processing;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.UUID;

/** deixar-agindo (DEC-539): recusas do ciclo aplica, deixa agir, revisa. */
@Getter
public class ProcessingException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    /** Quem esta em revisao ou no acabamento, no {@code REVIEW_IN_PROGRESS}: o app diz "Termine a revisão de … primeiro". */
    private final UUID attendanceId;
    private final String clientName;

    private ProcessingException(HttpStatus status, String code, String message, UUID attendanceId, String clientName) {
        super(message);
        this.status = status;
        this.code = code;
        this.attendanceId = attendanceId;
        this.clientName = clientName;
    }

    public static ProcessingException disabled() {
        return new ProcessingException(HttpStatus.NOT_FOUND, "PROCESSING_DISABLED",
                "O tempo agindo não está disponível para esta conta.", null, null);
    }

    public static ProcessingException serviceWithoutProcessing() {
        return new ProcessingException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_WITHOUT_PROCESSING",
                "Este atendimento não tem serviço com tempo agindo.", null, null);
    }

    public static ProcessingException invalidMinutes() {
        return new ProcessingException(HttpStatus.UNPROCESSABLE_ENTITY, "PROCESSING_TIME_INVALID",
                "O tempo agindo precisa ficar entre 1 minuto e 24 horas.", null, null);
    }

    public static ProcessingException reviewInProgress(Attendance reviewed) {
        String name = reviewed.getClient() != null ? reviewed.getClient().getFirstName() : reviewed.getGuestName();
        String stage = reviewed.getFinishingStartedAt() != null ? "o acabamento" : "a revisão"; // DEC-562
        return new ProcessingException(HttpStatus.CONFLICT, "REVIEW_IN_PROGRESS",
                name == null ? "Termine primeiro " + stage + " em andamento." : "Termine " + stage + " de " + name + " primeiro.",
                reviewed.getId(), name);
    }
}
