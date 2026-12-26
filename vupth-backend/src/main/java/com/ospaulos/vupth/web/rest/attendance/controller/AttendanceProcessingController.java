package com.ospaulos.vupth.web.rest.attendance.controller;

import com.ospaulos.vupth.api.queue.dto.response.QueueResponse;
import com.ospaulos.vupth.domain.attendance.processing.ProcessingService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** deixar-agindo (DEC-539): deixar agir e revisar. Iniciar, pausar e finalizar seguem no {@link AttendanceController}. */
@RestController
@RequestMapping("/attendances")
@RequiredArgsConstructor
public class AttendanceProcessingController {

    /** Sem corpo ou sem {@code minutes}: o tempo agindo do servico. */
    public record ProcessRequest(Integer minutes) {}

    private final ProcessingService processingService;
    private final QueueWebSocketPublisher queuePublisher;

    @PatchMapping("/{attendanceId}/process")
    public ResponseEntity<QueueResponse> process(@PathVariable UUID attendanceId,
                                                 @RequestBody(required = false) ProcessRequest request,
                                                 @AuthenticationPrincipal UserDetailsImpl principal) {
        return published(processingService.process(principal.getUserId(), attendanceId,
                request != null ? request.minutes() : null));
    }

    /** {@code minutes}: quanto falta a partir de agora, como o cronometro mostra. */
    @PatchMapping("/{attendanceId}/processing-time")
    public ResponseEntity<QueueResponse> changeTime(@PathVariable UUID attendanceId, @RequestBody ProcessRequest request,
                                                    @AuthenticationPrincipal UserDetailsImpl principal) {
        return published(processingService.changeTime(principal.getUserId(), attendanceId, request.minutes()));
    }

    @PatchMapping("/{attendanceId}/review")
    public ResponseEntity<QueueResponse> review(@PathVariable UUID attendanceId,
                                                @AuthenticationPrincipal UserDetailsImpl principal) {
        return published(processingService.review(principal.getUserId(), attendanceId));
    }

    /** Comeca a finalizacao; terminar segue no {@code /finish}. */
    @PatchMapping("/{attendanceId}/finishing")
    public ResponseEntity<QueueResponse> startFinishing(@PathVariable UUID attendanceId,
                                                        @AuthenticationPrincipal UserDetailsImpl principal) {
        return published(processingService.startFinishing(principal.getUserId(), attendanceId));
    }

    private ResponseEntity<QueueResponse> published(QueueResponse response) {
        queuePublisher.broadcastQueue(response.establishmentId());
        return ResponseEntity.ok(response);
    }
}
