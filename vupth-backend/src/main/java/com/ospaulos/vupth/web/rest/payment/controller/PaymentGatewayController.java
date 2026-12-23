package com.ospaulos.vupth.web.rest.payment.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * asaas-sandbox-no-fluxo (DEC-119): o estado da conexao com o Asaas. Os apps leem {@code GET /payment-gateway} (publico, sem dado
 * sensivel): conectado, mostram o pagamento do Asaas; desconectado, o de sempre. O Painel liga e desliga em
 * {@code /admin/settings/asaas-connection}, sem deploy; a chave e a URL (sandbox ou real) vem das variaveis de ambiente.
 */
@RestController
@RequiredArgsConstructor
public class PaymentGatewayController {

    private final PaymentGatewayService gateway;
    private final AsaasProperties properties;
    private final com.ospaulos.vupth.domain.admin.service.AdminTotpService totp;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(@JsonProperty("connected") boolean connected, @JsonProperty("mode") String mode,
                        @JsonProperty("notice") Notice notice,
                        // DEC-273 e DEC-327: a trava do CPF ja vale para o usuario logado (o prazo dele venceu); sem login, false
                        @JsonProperty("cpf_required") Boolean cpfRequired,
                        // DEC-273: o usuario logado recebe dinheiro (dono ou profissional) e esta sem CPF; null sem login ou cliente
                        @JsonProperty("cpf_pending") Boolean cpfPending,
                        // DEC-327: a 00:00 (fuso da loja, enviada com Z) do 7o dia depois da leitura dos termos pelo usuario logado;
                        // null sem login, sem o Asaas REAL ligado ou sem a leitura.
                        // O Partner mostra o aviso ao abrir a loja ou a fila, com este prazo, e so abre depois do "Ciente".
                        @JsonProperty("cpf_deadline") java.time.OffsetDateTime cpfDeadline) {
        public State(boolean connected, String mode) {
            this(connected, mode, null, null, null, null);
        }
    }

    /** virada-do-gateway: o aviso de 7 dias aos profissionais; so existe com o Asaas REAL ligado e o prazo correndo. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Notice(@JsonProperty("opened_at") java.time.OffsetDateTime openedAt,
                         @JsonProperty("changes_at") java.time.OffsetDateTime changesAt) {}

    /** {@code totp}: o codigo do segundo fator, conferido a cada mudanca. */
    public record Connection(@NotNull @JsonProperty("connected") Boolean connected, @Size(max = 40) String totp) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminState(@JsonProperty("connected") boolean connected, @JsonProperty("mode") String mode,
                             @JsonProperty("configured") boolean configured,
                             // virada-do-gateway: quando a regra de recebimento muda (REAL ligado + 7 dias); o Painel mostra "vale a partir de"
                             @JsonProperty("changes_at") java.time.OffsetDateTime changesAt) {}

    @GetMapping("/payment-gateway")
    public ResponseEntity<State> state(
            @AuthenticationPrincipal UserDetailsImpl user) {
        boolean connected = gateway.connected();
        var notice = gateway.notice().map(n -> new Notice(n.openedAt(), n.changesAt())).orElse(null);
        Boolean pending = user != null && cpfLock != null && cpfLock.pending(user.getUserId()) ? Boolean.TRUE
                : (user != null && cpfLock != null ? Boolean.FALSE : null);
        java.time.OffsetDateTime deadline = user != null && cpfLock != null ? cpfLock.deadline(user.getUserId()) : null;
        boolean required = deadline != null && !java.time.OffsetDateTime.now().isBefore(deadline);
        return ResponseEntity.ok(new State(connected, connected ? gateway.mode() : null, notice,
                required, pending, utc(deadline)));
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.payment.service.CpfLock cpfLock;

    /** DEC-274: instante com Z. */
    private static java.time.OffsetDateTime utc(java.time.OffsetDateTime at) {
        return at == null ? null : at.withOffsetSameInstant(java.time.ZoneOffset.UTC);
    }

    @GetMapping("/admin/settings/asaas-connection")
    public ResponseEntity<AdminState> adminState() {
        return ResponseEntity.ok(adminView());
    }

    @PutMapping("/admin/settings/asaas-connection")
    public ResponseEntity<AdminState> setConnection(@AuthenticationPrincipal UserDetailsImpl user,
                                                    org.springframework.security.core.Authentication auth,
                                                    @RequestBody @Valid Connection body) {
        // o token de teste so existe no sandbox, e quem o emitiu ja provou o segundo fator
        boolean testToken = auth.getAuthorities().stream().anyMatch(a ->
                com.ospaulos.vupth.infrastructure.security.jwt.token.TestTokenPolicy.AUTHORITY.equals(a.getAuthority()));
        if (!testToken) {
            totp.requireCode(user.getUserId(), body.totp());
        }
        gateway.setConnected(body.connected(), user.getUserId());
        return ResponseEntity.ok(adminView());
    }

    private AdminState adminView() {
        return new AdminState(gateway.connected(), gateway.mode(), properties.keyConfigured(),
                gateway.changesAtIfConnected().orElse(null));
    }
}
