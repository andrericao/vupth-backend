package com.ospaulos.vupth.web.rest.admin;

import com.ospaulos.vupth.domain.payment.service.AsaasCheckService;
import com.ospaulos.vupth.domain.payment.service.AsaasCheckService.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** GET /admin/finance/asaas-check — conferencia so leitura do Asaas contra o app (conferencia-do-asaas, DEC-407/408). So ADMIN. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/finance")
public class AdminAsaasCheckController {

    private final AsaasCheckService service;

    @GetMapping("/asaas-check")
    public ResponseEntity<Report> check(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(service.check(from, to));
    }
}
