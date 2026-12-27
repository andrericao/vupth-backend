package com.ospaulos.vupth.web.rest.professional.controller;

import com.ospaulos.vupth.api.professional.dto.request.OpenTodayRequest;
import com.ospaulos.vupth.api.professional.dto.request.ReleaseAgendaRequest;
import com.ospaulos.vupth.api.professional.dto.response.OpenTodayResponse;
import com.ospaulos.vupth.api.professional.usecase.OpenTodayUseCase;
import com.ospaulos.vupth.domain.establishment.service.EstablishmentAutoCloseScheduler;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Abrir a loja num dia fechado, so por hoje (DEC-473/476). Do proprio profissional, dono ou nao (DEC-159). */
@RestController
@RequestMapping("/professional/me/hours/today")
@RequiredArgsConstructor
public class OpenTodayController {

    private final OpenTodayUseCase useCase;
    private final QueueWebSocketPublisher queuePublisher;
    private final EstablishmentAutoCloseScheduler autoCloseScheduler;

    @GetMapping
    public ResponseEntity<OpenTodayResponse> get(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(useCase.get(user.getUserId()));
    }

    @PostMapping
    public ResponseEntity<OpenTodayResponse> open(@RequestBody @Valid OpenTodayRequest request,
                                                  @AuthenticationPrincipal UserDetailsImpl user) {
        OpenTodayUseCase.Result result = useCase.open(user.getUserId(), request);
        queuePublisher.broadcastQueue(result.establishmentId());
        autoCloseScheduler.reschedule(); // o fechamento automatico segue a hora de hoje
        return ResponseEntity.ok(result.response());
    }

    /** O toggle "Agenda liberada": so hoje e so para clientes novos (DEC-583). */
    @PatchMapping
    public ResponseEntity<OpenTodayResponse> releaseAgenda(@RequestBody @Valid ReleaseAgendaRequest request,
                                                           @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(useCase.releaseAgenda(user.getUserId(), request.agendaReleased()));
    }
}
