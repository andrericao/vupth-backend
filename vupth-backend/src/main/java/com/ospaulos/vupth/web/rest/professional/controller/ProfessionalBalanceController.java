package com.ospaulos.vupth.web.rest.professional.controller;

import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Balance;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Origin;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService.Statement;
import com.ospaulos.vupth.domain.shared.SearchPeriod;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * saldo-com-filtro (BAK-13, DEC-389/399): as duas abas do saldo do profissional. {@code dateFrom}/{@code dateTo} sao dias inclusos no
 * fuso da loja (sem datas, o mes corrente); {@code origin} = {@code SERVICE} ou {@code BONUS} (sem ele, tudo).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/professional/me")
public class ProfessionalBalanceController {

    private final ProfessionalBalanceService service;

    /** Aba Saldo (o total do periodo, por origem) e aba Pendentes (de hoje, nao segue o periodo). */
    @GetMapping("/balance")
    public ResponseEntity<Balance> balance(@AuthenticationPrincipal UserDetailsImpl user,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
                                           @RequestParam(required = false) Origin origin) {
        SearchPeriod.check(dateFrom, dateTo);
        return ResponseEntity.ok(service.balance(user.getUserId(), dateFrom, dateTo, origin));
    }

    /** O extrato do periodo, do mais novo ao mais antigo, paginado (padrao 20, maximo 100). */
    @GetMapping("/statement")
    public ResponseEntity<Statement> statement(@AuthenticationPrincipal UserDetailsImpl user,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
                                               @RequestParam(required = false) Origin origin,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        SearchPeriod.check(dateFrom, dateTo);
        return ResponseEntity.ok(service.statement(user.getUserId(), dateFrom, dateTo, origin, page, size));
    }
}
