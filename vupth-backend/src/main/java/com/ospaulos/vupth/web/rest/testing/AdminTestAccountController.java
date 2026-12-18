package com.ospaulos.vupth.web.rest.testing;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.pricepolicy.service.PricePolicyService;
import com.ospaulos.vupth.domain.testing.TestAccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * conta-de-teste-do-saldo (18/12): o botao do Painel da dev que monta a conta de teste do Saldo. So ADMIN, com a permissao FINANCE.
 * A senha vem no corpo e nunca volta na resposta nem vai ao log. Na producao a rota nao existe (ver {@link TestAccountService}).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/test-accounts")
@ConditionalOnProperty(prefix = "vupth.test-seed", name = "enabled", havingValue = "true")
public class AdminTestAccountController {

    private final TestAccountService service;
    private final PricePolicyService pricePolicy;

    public record CreateRequest(@NotBlank @JsonProperty("password") String password) {
        @Override
        public String toString() {
            return "CreateRequest[password=***]";
        }
    }

    public record Response(@JsonProperty("email") String email, @JsonProperty("professional_id") UUID professionalId,
                           @JsonProperty("establishment_id") UUID establishmentId,
                           @JsonProperty("expected") TestAccountService.Expected expected,
                           @JsonProperty("price_changes") List<PricePolicyService.Change> priceChanges) {}

    @PostMapping
    public ResponseEntity<Response> create(@RequestBody @Valid CreateRequest body) {
        TestAccountService.Created created = service.create(body.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(new Response(TestAccountService.EMAIL, created.professionalId(),
                created.establishmentId(), TestAccountService.EXPECTED, pricePolicy.status(created.professionalId()).changes()));
    }
}
