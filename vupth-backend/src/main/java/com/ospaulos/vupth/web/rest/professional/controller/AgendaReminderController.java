package com.ospaulos.vupth.web.rest.professional.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.cut.service.AgendaReminderService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Aviso diario de agenda do profissional (DEC-302): {@code GET /professional/me/agenda-reminder} e o "nao ver mais". */
@RestController
@RequestMapping("/professional/me/agenda-reminder")
@RequiredArgsConstructor
public class AgendaReminderController {

    private final AgendaReminderService service;

    public record HideRequest(@JsonProperty("hidden") Boolean hidden) {
    }

    @GetMapping
    public ResponseEntity<AgendaReminderService.AgendaReminderResponse> get(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(service.get(user.getUserId()));
    }

    @PutMapping("/next-week")
    public ResponseEntity<AgendaReminderService.AgendaReminderResponse> hide(
            @RequestBody HideRequest request, @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(service.hideNextWeek(user.getUserId(), request == null || !Boolean.FALSE.equals(request.hidden())));
    }
}
