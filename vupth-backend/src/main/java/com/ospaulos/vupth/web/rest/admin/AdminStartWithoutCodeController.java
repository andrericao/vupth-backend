package com.ospaulos.vupth.web.rest.admin;

import com.ospaulos.vupth.domain.attendance.startcode.AdminStartWithoutCodeService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

/** GET /admin/start-without-code (DEC-303) — quem inicia atendimento sem o codigo do cliente; padrao: ultimos 30 dias. */
@RestController
@RequiredArgsConstructor
public class AdminStartWithoutCodeController {

    private final AdminStartWithoutCodeService service;

    @GetMapping("/admin/start-without-code")
    public ResponseEntity<AdminStartWithoutCodeService.Report> report(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        com.ospaulos.vupth.domain.shared.SearchPeriod.check(from, to);
        return ResponseEntity.ok(service.report(from, to));
    }
}
