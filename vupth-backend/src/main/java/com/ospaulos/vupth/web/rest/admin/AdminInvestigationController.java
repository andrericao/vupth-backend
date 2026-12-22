package com.ospaulos.vupth.web.rest.admin;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.investigation.InvestigationService;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Item;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Page;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Status;
import com.ospaulos.vupth.domain.investigation.InvestigationService.Type;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** A secao "Investigar" do Painel (eventos-para-investigar, DEC-416): a lista e o "marcar como resolvido". Dono e FINANCE (DEC-422). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/investigate")
public class AdminInvestigationController {

    private final InvestigationService service;

    public record ResolveRequest(
            @NotNull @JsonProperty("type") Type type,
            @NotBlank @Size(max = 60) @JsonProperty("payment_id") String paymentId,
            @Size(max = 300) @JsonProperty("note") String note) {
    }

    @GetMapping
    public ResponseEntity<Page> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Type type,
            @RequestParam(required = false) Status status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(service.list(from, to, type, status, page, size));
    }

    @PostMapping("/resolve")
    public ResponseEntity<Item> resolve(@AuthenticationPrincipal UserDetailsImpl user, @RequestBody @Valid ResolveRequest body) {
        return ResponseEntity.ok(service.resolve(body.type(), body.paymentId(), body.note(), user.getUserId()));
    }
}
