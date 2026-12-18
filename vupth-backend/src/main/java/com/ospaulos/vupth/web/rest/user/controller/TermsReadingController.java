package com.ospaulos.vupth.web.rest.user.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.terms.service.TermsReadingService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

/**
 * aceite-dos-termos-da-virada (DEC-323, contrato com o Partner PAR-19): {@code GET} diz a versao exigida, se a pessoa precisa ler
 * e quando leu; {@code POST} e o "Li" (204). Versao diferente da exigida: 409 {@code TERMS_VERSION_OUTDATED}.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("profile/me/terms-reading")
public class TermsReadingController {

    private final TermsReadingService service;

    public record StatusResponse(
            @JsonProperty("version") String version,
            @JsonProperty("required") boolean required,
            @JsonProperty("read_at") OffsetDateTime readAt) {
        static StatusResponse of(TermsReadingService.Status s) {
            return new StatusResponse(s.version(), s.required(), s.readAt());
        }
    }

    public record ReadRequest(@NotBlank @JsonProperty("version") String version) {}

    @GetMapping
    public ResponseEntity<StatusResponse> status(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(StatusResponse.of(service.status(user.getUserId())));
    }

    @PostMapping
    public ResponseEntity<Void> read(@AuthenticationPrincipal UserDetailsImpl user, @RequestBody @Valid ReadRequest request) {
        service.read(user.getUserId(), request.version());
        return ResponseEntity.noContent().build();
    }
}
