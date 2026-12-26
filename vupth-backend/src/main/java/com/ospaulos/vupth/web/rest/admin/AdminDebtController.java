package com.ospaulos.vupth.web.rest.admin;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.debt.service.DebtDetailService;
import com.ospaulos.vupth.domain.debt.service.ProfessionalDebtService;
import com.ospaulos.vupth.domain.debt.service.ProfessionalDebtService.Row;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * divida-por-fora-e-abatimento (DEC-115): o Painel liga a divida real (so depois de o Asaas estar implantado; ate la tudo e
 * teste), ve quem deve e quita depois do Pix ao app.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin")
public class AdminDebtController {

    private final ProfessionalDebtService debts;
    private final AppSettingService settings;
    private final DebtDetailService details;
    private final com.ospaulos.vupth.domain.admin.service.AdminTotpService totp;

    public record Flag(@NotNull @JsonProperty("real") Boolean real) {}

    /** {@code totp}: o codigo do segundo fator, conferido a cada mudanca. */
    public record FlagChange(@NotNull @JsonProperty("real") Boolean real,
                             @jakarta.validation.constraints.Size(max = 40) String totp) {}

    public record Settled(@JsonProperty("settled_amount") BigDecimal settledAmount) {}

    @GetMapping("/settings/debt")
    public ResponseEntity<Flag> flag() {
        return ResponseEntity.ok(new Flag(debts.isReal()));
    }

    @PutMapping("/settings/debt")
    public ResponseEntity<Flag> setFlag(@AuthenticationPrincipal UserDetailsImpl user, @RequestBody @jakarta.validation.Valid FlagChange body) {
        totp.requireCode(user.getUserId(), body.totp());
        settings.setFlag(AppSettingService.DEBT_REAL, body.real(), user.getUserId());
        return ResponseEntity.ok(new Flag(debts.isReal()));
    }

    @GetMapping("/debts")
    public ResponseEntity<List<Row>> open() {
        return ResponseEntity.ok(debts.openRows());
    }

    /** DEC-479: a soma das linhas de {@code /debts}, a divida real e a simulada em separado. */
    public record Totals(@JsonProperty("real") BigDecimal real, @JsonProperty("simulated") BigDecimal simulated) {}

    @GetMapping("/debts/totals")
    public ResponseEntity<Totals> totals() {
        List<Row> rows = debts.openRows();
        return ResponseEntity.ok(new Totals(sum(rows, false), sum(rows, true)));
    }

    private static BigDecimal sum(List<Row> rows, boolean simulated) {
        return rows.stream().filter(r -> r.simulated() == simulated).map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** divida-detalhada-para-o-painel (DEC-420/427): o total do profissional separado, um item por atendimento, sem o cliente. */
    @GetMapping("/debts/{professionalId}")
    public ResponseEntity<DebtDetailService.Detail> detail(@PathVariable UUID professionalId) {
        return ResponseEntity.ok(details.detail(professionalId));
    }

    @PostMapping("/debts/{professionalId}/settle")
    public ResponseEntity<Settled> settle(@PathVariable UUID professionalId) {
        return ResponseEntity.ok(new Settled(debts.settle(professionalId)));
    }
}
