package com.ospaulos.vupth.web.rest.attendance.controller;

import com.ospaulos.vupth.api.attendance.dto.request.CutRequestRequest;
import com.ospaulos.vupth.api.attendance.dto.response.CutRequestResponse;
import com.ospaulos.vupth.domain.attendance.cut.service.CutRequestExpiryScheduler;
import com.ospaulos.vupth.domain.attendance.cut.service.CutRequestService;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Pedido de corte (BUG5 C2 — "solicitar corte"). Quando a loja esta fechada p/ novos (gate C1), o
 * cliente registrado nao entra sozinho; registra aqui um pedido sob aprovacao que o profissional
 * aceita/recusa (fatia 2) e que expira sozinho em 5min sem resposta (fatia 3).
 */
@RestController
@RequestMapping("/attendances/cut-requests")
@AllArgsConstructor
@Slf4j
public class AttendanceCutRequestController {

    private final CutRequestService cutRequestService;
    private final CutRequestExpiryScheduler expiryScheduler;
    private final com.ospaulos.vupth.domain.payment.service.PaymentService paymentService;
    private final com.ospaulos.vupth.domain.client.service.ClientPenaltyService clientPenaltyService;

    /**
     * POST /attendances/cut-requests — o cliente autenticado (clientId do JWT) solicita um corte.
     * 201 com o pedido (PENDING + expiresAt; {@code expiresAt} nulo = pedido para outro dia, ativo ate o
     * profissional decidir — DEC-27). Sempre aceito, com a loja aberta ou fechada e o profissional em Fora
     * ou com a fila fechada (DEC-27). Erros: 422 servico de outro profissional, 404
     * profissional/servico/loja inexistente. Requer ROLE_CLIENT.
     */
    @PostMapping
    public ResponseEntity<CutRequestResponse> createCutRequest(
            @RequestBody @Valid CutRequestRequest request,
            @AuthenticationPrincipal UserDetailsImpl principal) {

        log.info("CUT-REQUEST CONTROLLER CREATE — client={} professional={} establishment={}",
                principal.getUserId(), request.professionalId(), request.establishmentId());

        // pagamento-pix: com atendimento finalizado sem pagar, nada de pedido de corte (409 PAYMENT_PENDING)
        if (termsReading != null) {
            termsReading.assertRead(principal.getUserId()); // DEC-362: 409 TERMS_NOT_READ
        }
        if (clientCpf != null) {
            clientCpf.assertInformed(principal.getUserId()); // DEC-522: 409 CPF_REQUIRED
        }
        paymentService.assertNoPendingPayment(principal.getUserId());
        // limite-de-duas-multas (DEC-83): com 2 multas devidas, so marca depois de quitar (409 PENALTY_LIMIT_REACHED)
        clientPenaltyService.assertWithinLimit(principal.getUserId());

        CutRequestResponse response = cutRequestService.createCutRequest(request, principal.getUserId());
        expiryScheduler.reschedule(); // pos-commit: arma o timer de auto-nega para a nova cabeca (fatia 3)
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * GET /attendances/cut-requests — lista os pedidos PENDING dirigidos ao profissional logado
     * (professionalId do JWT), do mais antigo ao mais novo. Desbloqueia a UI do Partner: caminho de
     * recuperacao quando o WS `CUT_REQUESTED` foi perdido (app fechado) + fonte da lista de pendentes.
     * 200 sempre (lista vazia se nenhum). Requer PROFESSIONAL role.
     */
    @GetMapping
    public ResponseEntity<List<CutRequestResponse>> listPending(
            @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("CUT-REQUEST CONTROLLER LIST PENDING — professional={}", principal.getUserId());
        return ResponseEntity.ok(cutRequestService.listPendingForProfessional(principal.getUserId()));
    }

    /**
     * PATCH /attendances/cut-requests/{id}/accept — o profissional dono ACEITA (fatia 2): nasce um
     * Attendance SCHEDULED na cauda da fila e o cliente e notificado. Requer PROFESSIONAL role.
     * Erros: 409 nao-PENDING (`CUT_REQUEST_NOT_PENDING`) / expirado (`CUT_REQUEST_EXPIRED`),
     * 403 nao-dono, 404 inexistente.
     */
    @PatchMapping("/{id}/accept")
    public ResponseEntity<CutRequestResponse> accept(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestBody(required = false) AcceptBody body,
            @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("CUT-REQUEST CONTROLLER ACCEPT — id={} professional={}", id, principal.getUserId());
        UUID professionalId = principal.getUserId();
        // DEC-302: aceitar um pedido de dia sem agenda libera o dia, e os outros pedidos daquele dia entram juntos, menos os
        // recusados no corpo (refuse_ids). Cada um na sua transacao: um que nao couber nao desfaz o aceite; ele vence com aviso.
        List<UUID> sameDay = cutRequestService.acceptPreview(id, professionalId).stream()
                .map(CutRequestResponse::id).filter(other -> !other.equals(id)).toList();
        java.util.Set<UUID> refused = body == null || body.refuseIds() == null ? java.util.Set.of() : java.util.Set.copyOf(body.refuseIds());
        CutRequestResponse response = cutRequestService.acceptCutRequest(id, professionalId, false);
        for (UUID other : sameDay) {
            try {
                if (refused.contains(other)) {
                    cutRequestService.refuseCutRequest(other, professionalId);
                } else {
                    cutRequestService.acceptCutRequest(other, professionalId, false);
                }
            } catch (RuntimeException e) {
                log.warn("CUT-REQUEST CONTROLLER ACCEPT — pedido {} do mesmo dia nao entrou: {}", other, e.getMessage());
            }
        }
        cutRequestService.expireRequestsForOpenedDays(professionalId);
        expiryScheduler.reschedule(); // a cabeca pode ter mudado (este saiu de PENDING) -> reaponta o timer
        return ResponseEntity.ok(response);
    }

    /** Corpo opcional do aceite (DEC-302): os pedidos do mesmo dia que o profissional recusa ao liberar o dia. */
    public record AcceptBody(@com.fasterxml.jackson.annotation.JsonProperty("refuse_ids") List<UUID> refuseIds) {
    }

    /**
     * GET /attendances/cut-requests/{id}/accept-preview (DEC-302) — antes de confirmar o aceite de um pedido de dia sem agenda:
     * quem entra junto (o proprio pedido primeiro e os outros do mesmo dia, pelo horario). Requer PROFESSIONAL.
     */
    @GetMapping("/{id}/accept-preview")
    public ResponseEntity<List<CutRequestResponse>> acceptPreview(
            @PathVariable UUID id, @AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(cutRequestService.acceptPreview(id, principal.getUserId()));
    }

    /** GET /attendances/cut-requests/mine (DEC-302) — os pedidos pendentes do cliente logado ("aguardando"). Requer CLIENT. */
    @GetMapping("/mine")
    public ResponseEntity<List<CutRequestResponse>> mine(@AuthenticationPrincipal UserDetailsImpl principal) {
        return ResponseEntity.ok(cutRequestService.listPendingForClient(principal.getUserId()));
    }

    /** PATCH /attendances/cut-requests/{id}/cancel (DEC-302) — o cliente desiste do pedido pendente, sem multa. Requer CLIENT. */
    @PatchMapping("/{id}/cancel")
    public ResponseEntity<CutRequestResponse> cancel(
            @PathVariable UUID id, @AuthenticationPrincipal UserDetailsImpl principal) {
        CutRequestResponse response = cutRequestService.cancelByClient(id, principal.getUserId());
        expiryScheduler.reschedule();
        return ResponseEntity.ok(response);
    }

    /**
     * PATCH /attendances/cut-requests/{id}/refuse — o profissional dono RECUSA (fatia 2): o pedido
     * vira REFUSED e o cliente e notificado. Requer PROFESSIONAL role. Mesmos erros do accept
     * (exceto expirado).
     */
    @PatchMapping("/{id}/refuse")
    public ResponseEntity<CutRequestResponse> refuse(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserDetailsImpl principal) {
        log.info("CUT-REQUEST CONTROLLER REFUSE — id={} professional={}", id, principal.getUserId());
        CutRequestResponse response = cutRequestService.refuseCutRequest(id, principal.getUserId());
        expiryScheduler.reschedule(); // a cabeca pode ter mudado (este saiu de PENDING) -> reaponta o timer
        return ResponseEntity.ok(response);
    }

    /** cpf-do-cliente (DEC-522): com o Asaas ligado, sem o CPF nao entra (409 CPF_REQUIRED). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.client.service.ClientCpfService clientCpf;

    /** termos-como-pendencia (DEC-362): sem ler a versao exigida dos termos, nao entra (409 TERMS_NOT_READ). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.terms.service.TermsReadingService termsReading;
}
