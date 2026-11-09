package com.ospaulos.vupth.web.rest.vacancy;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.queue.service.QueueService;
import com.ospaulos.vupth.domain.queue.vacancy.service.VacancyService;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Vaga aberta por queda brusca e monitoramento de vaga (DEC-191). Sem chave: vale para todos.
 *
 * <ul>
 *   <li>{@code GET /vacancies/me}: as vagas abertas oferecidas ao cliente.</li>
 *   <li>{@code GET /vacancies/{id}}: uma vaga (404 para quem nao a recebeu).</li>
 *   <li>{@code POST /vacancies/{id}/accept} {@code {service_item_id?}}: aceite atomico; 409 VACANCY_FILLED para quem chega depois.</li>
 *   <li>{@code POST /vacancy-watches} {@code {establishment_id, professional_id?, service_type}}; {@code GET /vacancy-watches/me};
 *   {@code DELETE /vacancy-watches/{id}}.</li>
 * </ul>
 */
@RestController
@RequiredArgsConstructor
public class VacancyController {

    private final VacancyService service;
    private final QueueService queueService;
    private final QueueWebSocketPublisher queuePublisher;

    public record AcceptBody(@JsonProperty("service_item_id") UUID serviceItemId) {}

    public record WatchBody(@NotNull @JsonProperty("establishment_id") UUID establishmentId,
                            @JsonProperty("professional_id") UUID professionalId,
                            @NotNull @JsonProperty("service_type") ServiceItemType serviceType) {}

    /** 2+ servicos (DEC-191): {@code mode} ALL ("os dois") ou ANY ("o que vier primeiro"); um servico so dispensa o modo. */
    public record WatchGroupBody(@NotNull @JsonProperty("establishment_id") UUID establishmentId,
                                 @JsonProperty("professional_id") UUID professionalId,
                                 @NotNull @JsonProperty("service_types") List<ServiceItemType> serviceTypes,
                                 @JsonProperty("mode") String mode) {}

    @GetMapping("/vacancies/me")
    public ResponseEntity<List<VacancyService.VacancyView>> mine(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(service.openForClient(user.getUserId()));
    }

    @GetMapping("/vacancies/{id}")
    public ResponseEntity<VacancyService.VacancyView> get(@PathVariable UUID id, @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(service.get(id, user.getUserId()));
    }

    @PostMapping("/vacancies/{id}/accept")
    public ResponseEntity<VacancyService.VacancyView> accept(@PathVariable UUID id, @RequestBody(required = false) AcceptBody body,
                                                             @AuthenticationPrincipal UserDetailsImpl user) {
        VacancyService.VacancyView v = service.accept(id, user.getUserId(), body == null ? null : body.serviceItemId());
        // a fila mudou (quem aceitou entrou no inicio da vaga): recalcula e avisa a loja ao vivo
        queueService.recalculateAfterQueueChange(v.professionalId());
        queuePublisher.broadcastQueue(v.establishmentId());
        return ResponseEntity.ok(v);
    }

    @PostMapping("/vacancy-watches")
    public ResponseEntity<VacancyService.WatchView> watch(@RequestBody @Valid WatchBody body,
                                                          @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.watch(user.getUserId(), body.establishmentId(), body.professionalId(), body.serviceType()));
    }

    @PostMapping("/vacancy-watches/group")
    public ResponseEntity<List<VacancyService.WatchView>> watchGroup(@RequestBody @Valid WatchGroupBody body,
                                                                     @AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.watchGroup(user.getUserId(), body.establishmentId(),
                body.professionalId(), body.serviceTypes(), body.mode()));
    }

    @GetMapping("/vacancy-watches/me")
    public ResponseEntity<List<VacancyService.WatchView>> myWatches(@AuthenticationPrincipal UserDetailsImpl user) {
        return ResponseEntity.ok(service.myWatches(user.getUserId()));
    }

    @DeleteMapping("/vacancy-watches/{id}")
    public ResponseEntity<Void> cancelWatch(@PathVariable UUID id, @AuthenticationPrincipal UserDetailsImpl user) {
        service.cancelWatch(id, user.getUserId());
        return ResponseEntity.noContent().build();
    }
}
