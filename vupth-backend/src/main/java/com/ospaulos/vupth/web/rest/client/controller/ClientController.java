package com.ospaulos.vupth.web.rest.client.controller;

import com.ospaulos.vupth.api.client.dto.response.ClientResponse;
import com.ospaulos.vupth.api.client.dto.response.PendingPenaltiesResponse;
import com.ospaulos.vupth.api.client.dto.response.PenaltyPaymentResponse;
import com.ospaulos.vupth.api.client.usecase.GetClientUseCase;
import com.ospaulos.vupth.domain.client.service.ClientPenaltyService;
import com.ospaulos.vupth.domain.client.service.PenaltyPaymentService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/clients")
@RequiredArgsConstructor
public class ClientController {

    private final GetClientUseCase getClientUseCase;
    private final ClientPenaltyService clientPenaltyService;
    private final PenaltyPaymentService penaltyPaymentService;
    private final com.ospaulos.vupth.domain.client.service.ClientAbsenceService clientAbsenceService;
    private final com.ospaulos.vupth.domain.client.service.PenaltyContestService penaltyContestService;
    private final com.ospaulos.vupth.domain.client.service.ClientCpfService clientCpfService;

    @GetMapping("/{id}")
    //@PreAuthorize("hasRole('PROFESSIONAL')")
    public ResponseEntity<ClientResponse> getClient(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetailsImpl user){

        log.info("CLIENT CONTROLLER BEGINS");

        ClientResponse response = getClientUseCase.execute(id);

        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /**
     * Multas que o cliente logado ainda deve (D4). O app as soma aos servicos marcados antes de entrar
     * na fila e cita cada uma pela origem ("corte do dia tal com o profissional tal").
     */
    @GetMapping("/me/pending-penalties")
    public ResponseEntity<PendingPenaltiesResponse> pendingPenalties(
            @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(clientPenaltyService.pending(user.getUserId()));
    }

    /**
     * tres-faltas-pagar-adiantado (DEC-105/115): as ocorrencias do cliente logado (nao cheguei e saida da fila), o limite (3) e se o
     * agendamento dele sai com a marca de pagamento adiantado. Entrar na fila no dia nunca e barrado.
     */
    @GetMapping("/me/absences")
    public ResponseEntity<com.ospaulos.vupth.domain.client.service.ClientAbsenceService.Status> absences(
            @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(clientAbsenceService.statusOf(user.getUserId()));
    }

    /** Sem o CPF no toString: o record imprime todos os campos, e o CPF nao pode ir a log. */
    public record CpfRequest(
            @jakarta.validation.constraints.Size(max = 20, message = "CPF must be at most 20 characters")
            @com.fasterxml.jackson.annotation.JsonProperty("cpf") String cpf) {
        @Override
        public String toString() {
            return "CpfRequest[cpf=" + (cpf == null ? "null" : "***") + "]";
        }
    }

    /** cpf-do-cliente (DEC-522): se o CPF e exigido agora (a bolinha) e se ja foi informado. O numero nunca volta. */
    @GetMapping("/me/cpf")
    public ResponseEntity<com.ospaulos.vupth.domain.client.service.ClientCpfService.State> cpf(
            @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(clientCpfService.stateOf(user.getUserId()));
    }

    /** Guarda ou troca o CPF do cliente logado (cifrado). 422 CPF_INVALID se os digitos nao fecham. */
    @PutMapping("/me/cpf")
    public ResponseEntity<com.ospaulos.vupth.domain.client.service.ClientCpfService.State> saveCpf(
            @AuthenticationPrincipal UserDetailsImpl user, @RequestBody @jakarta.validation.Valid CpfRequest body) {
        return ResponseEntity.ok(clientCpfService.save(user.getUserId(), body.cpf()));
    }

    /**
     * Pagar a multa avulso (pagar-multa-avulso, DEC-83): gera o Pix do app com todas as multas pendentes agora.
     * 201 com o pagamento; 409 PENALTY_NOTHING_TO_PAY; 503 PENALTY_PIX_NOT_CONFIGURED. Sem multa nova e com um
     * pagamento ainda vigente, devolve esse (201 tambem, o mesmo pagamento).
     */
    @PostMapping("/me/penalties/pay")
    public ResponseEntity<PenaltyPaymentResponse> payPenalties(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(penaltyPaymentService.pay(user.getUserId()));
    }

    /** O estado de um pagamento da multa (PENDING, PAID ou EXPIRED), para o app saber quando acabou. */
    @GetMapping("/me/penalties/payments/{paymentId}")
    public ResponseEntity<PenaltyPaymentResponse> penaltyPayment(@AuthenticationPrincipal UserDetailsImpl user,
                                                                 @PathVariable java.util.UUID paymentId) {
        return ResponseEntity.ok(penaltyPaymentService.get(user.getUserId(), paymentId));
    }

    public record ContestRequest(
            @jakarta.validation.constraints.NotBlank @com.fasterxml.jackson.annotation.JsonProperty("reason") String reason) {}

    public record ContestResponse(
            @com.fasterxml.jackson.annotation.JsonProperty("penalty_id") UUID penaltyId,
            @com.fasterxml.jackson.annotation.JsonProperty("contested_at") java.time.OffsetDateTime contestedAt,
            @com.fasterxml.jackson.annotation.JsonProperty("reason") String reason) {}

    /**
     * multa-contestavel (F5): contesta uma multa pendente em ate 7 dias, com motivo (ate 300). A multa sai do total a pagar ate o ADMIN
     * decidir. 404 PENALTY_NOT_FOUND; 409 PENALTY_ALREADY_CONTESTED, PENALTY_CONTEST_EXPIRED ou PENALTY_NOT_CONTESTABLE; 422 PENALTY_CONTEST_REASON_INVALID.
     */
    @PostMapping("/me/penalties/{penaltyId}/contest")
    public ResponseEntity<ContestResponse> contestPenalty(@AuthenticationPrincipal UserDetailsImpl user,
                                                          @PathVariable UUID penaltyId,
                                                          @RequestBody @jakarta.validation.Valid ContestRequest body) {
        var e = penaltyContestService.contest(user.getUserId(), penaltyId, body.reason());
        return ResponseEntity.ok(new ContestResponse(e.getId(), e.getContestedAt(), e.getContestReason()));
    }
}
