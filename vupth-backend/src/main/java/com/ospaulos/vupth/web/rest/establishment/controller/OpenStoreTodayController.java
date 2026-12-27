package com.ospaulos.vupth.web.rest.establishment.controller;

import com.ospaulos.vupth.api.establishment.dto.request.OpenStoreTodayRequest;
import com.ospaulos.vupth.api.establishment.dto.response.OpenStoreTodayResponse;
import com.ospaulos.vupth.api.establishment.usecase.ManageBusinessHoursUseCase;
import com.ospaulos.vupth.domain.establishment.service.EstablishmentAutoCloseScheduler;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * O dono abre a loja num dia fechado sem ser ele a atender (DEC-487): define o horario de HOJE da loja, sem refeicoes. A semana
 * nao muda, e ninguem e posto para trabalhar: a loja fica aberta quando o primeiro profissional comeca (S28).
 */
@RestController
@RequestMapping("/establishment/{id}/hours/today")
@RequiredArgsConstructor
public class OpenStoreTodayController {

    private final ManageBusinessHoursUseCase useCase;
    private final QueueWebSocketPublisher queuePublisher;
    private final EstablishmentAutoCloseScheduler autoCloseScheduler;

    @GetMapping
    public OpenStoreTodayResponse get(@PathVariable UUID id, @AuthenticationPrincipal UserDetailsImpl user) {
        return useCase.getToday(user.getUserId(), id);
    }

    @PostMapping
    public OpenStoreTodayResponse open(@PathVariable UUID id, @RequestBody @Valid OpenStoreTodayRequest request,
                                       @AuthenticationPrincipal UserDetailsImpl user) {
        OpenStoreTodayResponse response = useCase.openToday(user.getUserId(), id, request);
        queuePublisher.broadcastQueue(id);
        autoCloseScheduler.reschedule(); // o fechamento automatico segue a hora de hoje
        return response;
    }
}
