package com.ospaulos.vupth.web.rest.testing;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.model.PenaltyType;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.infrastructure.security.jwt.filter.UserDetailsImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * multa-pendente-de-teste (CLI-23): o Maestro do "Contestar" precisa de uma conta com uma multa pendente de menos de 7 dias, e nao ha
 * como cria-la pela API sem um profissional marcando atraso. Este endpoint semeia essa multa para o PROPRIO cliente logado.
 *
 * <p><b>Nunca na producao:</b> o bean so existe com {@code vupth.test-seed.enabled=true}, que so o perfil de staging e os testes ligam. Sem a
 * propriedade (producao, dev local) a rota nem existe. Cria so uma multa para quem chama, nunca para outra conta.</p>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/test")
@ConditionalOnProperty(prefix = "vupth.test-seed", name = "enabled", havingValue = "true")
public class TestSeedController {

    static final BigDecimal AMOUNT = new BigDecimal("5.00");

    private final ClientRepository clients;
    private final ClientPenaltyEventRepository penalties;
    private final com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository professionals;
    private final com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository serviceItems;
    private final com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository attendances;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final com.ospaulos.vupth.domain.user.repository.UserRepository users;
    private final com.ospaulos.vupth.domain.terms.service.TermsReadingService termsReading;

    /** Teto por chamada: volume para medir, sem derrubar o staging. */
    static final int MAX_SEED = 2000;

    public record SeededAttendances(@JsonProperty("created") int created, @JsonProperty("days") int days) {}

    public record SeededPenalty(@JsonProperty("penalty_id") UUID penaltyId,
                                @JsonProperty("amount") BigDecimal amount,
                                @JsonProperty("created_at") OffsetDateTime createdAt) {}

    /** Uma multa de atraso (R$ 5,00, pendente, de agora) para o cliente logado. 404 se a conta nao for de cliente. */
    @PostMapping("/penalties")
    public ResponseEntity<SeededPenalty> seedPenalty(@AuthenticationPrincipal UserDetailsImpl user) {
        var client = clients.findById(user.getUserId()).orElse(null);
        if (client == null) {
            return ResponseEntity.notFound().build();
        }
        var saved = penalties.save(new ClientPenaltyEvent(client, PenaltyType.LATE_ARRIVAL, null, 0, AMOUNT));
        log.info("[TestSeed] multa de teste {} para o client={}", saved.getId(), user.getUserId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new SeededPenalty(saved.getId(), saved.getAmount(), saved.getCreatedAt()));
    }

    /**
     * historico-relatorios-lento (09/11): o banco do staging foi recriado e a conta nao tem cortes, entao a medida nao mede nada. Cria
     * {@code count} cortes FINALIZADOS (convidados, com os servicos do proprio profissional) espalhados nos ultimos {@code days} dias,
     * para o profissional logado. 404 se a conta nao for de profissional ou nao tiver servico; teto de {@value #MAX_SEED} por chamada.
     */
    @PostMapping("/finished-attendances")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<SeededAttendances> seedFinished(@AuthenticationPrincipal UserDetailsImpl user,
                                                         @org.springframework.web.bind.annotation.RequestParam(defaultValue = "300") int count,
                                                         @org.springframework.web.bind.annotation.RequestParam(defaultValue = "90") int days) {
        var pro = professionals.findById(user.getUserId()).orElse(null);
        var items = pro == null ? List.<com.ospaulos.vupth.domain.serviceItem.model.ServiceItem>of()
                : serviceItems.findByProfessionalId(pro.getId());
        if (pro == null || pro.getEstablishment() == null || items.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        int n = Math.max(1, Math.min(count, MAX_SEED));
        int span = Math.max(1, Math.min(days, 365));
        OffsetDateTime now = OffsetDateTime.now();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        List<com.ospaulos.vupth.domain.attendance.model.Attendance> batch = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            var item = items.get(random.nextInt(items.size()));
            OffsetDateTime start = now.minusDays(random.nextInt(span) + 1).minusMinutes(random.nextInt(8 * 60));
            int minutes = item.getEstimatedMinutes() == null ? 30 : item.getEstimatedMinutes();
            var a = new com.ospaulos.vupth.domain.attendance.model.Attendance();
            a.setProfessional(pro);
            a.setEstablishment(pro.getEstablishment());
            a.setGuestName("Teste " + (i + 1));
            a.setServiceItems(new ArrayList<>(List.of(item)));
            a.setScheduledTime(start);
            a.setStartTime(start);
            a.setEndTime(start.plusMinutes(minutes));
            a.setStatus(com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED);
            a.setTest(true);
            batch.add(a);
        }
        attendances.saveAll(batch);
        log.info("[TestSeed] {} cortes finalizados de teste nos ultimos {} dias para o professional={}", n, span, pro.getId());
        return ResponseEntity.status(HttpStatus.CREATED).body(new SeededAttendances(n, span));
    }

    public record ClearedTermsReading(@JsonProperty("user_id") UUID userId,
                                      @JsonProperty("removed") int removed,
                                      @JsonProperty("required") boolean required) {}

    /**
     * rota-de-teste-dos-termos (DEC-350): apaga a leitura dos termos de uma conta, para o Maestro conferir a leitura obrigatoria. Sem
     * {@code email}, a do proprio logado; com {@code email}, a dessa conta. 404 se o e-mail nao existir. A resposta diz se a conta
     * agora precisa ler ({@code required}): com a versao exigida igual a de base, continua {@code false} e a tela nao abre.
     */
    @org.springframework.web.bind.annotation.DeleteMapping("/terms-reading")
    public ResponseEntity<ClearedTermsReading> clearTermsReading(
            @AuthenticationPrincipal UserDetailsImpl user,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String email) {
        UUID target;
        if (email == null || email.isBlank()) {
            target = user.getUserId();
        } else {
            var found = users.findByEmail(email.trim()).orElse(null);
            if (found == null) {
                return ResponseEntity.notFound().build();
            }
            target = found.getId();
        }
        int removed = termsReading.clearReadings(target);
        log.info("[TestSeed] leitura dos termos apagada ({} linhas) do user={}", removed, target);
        return ResponseEntity.ok(new ClearedTermsReading(target, removed, termsReading.status(target).required()));
    }

    /**
     * SQL_SLOW da fila (09/11): separa a latencia pura do banco (ida e volta de um SELECT 1, media de {@code n}) do custo da consulta da
     * fila de espera (EXPLAIN ANALYZE com o Execution Time). Staging e testes; nada de dado pessoal na resposta.
     */
    @org.springframework.web.bind.annotation.GetMapping("/db-latency")
    public ResponseEntity<java.util.Map<String, Object>> dbLatency(
            @AuthenticationPrincipal UserDetailsImpl user,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "10") int n) {
        int runs = Math.max(1, Math.min(n, 50));
        long total = 0;
        long worst = 0;
        for (int i = 0; i < runs; i++) {
            long t0 = System.nanoTime();
            jdbc.queryForObject("SELECT 1", Integer.class);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            total += ms;
            worst = Math.max(worst, ms);
        }
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("select1_avg_ms", total / runs);
        out.put("select1_max_ms", worst);
        out.put("runs", runs);
        var pro = professionals.findById(user.getUserId()).orElse(null);
        if (pro != null && pro.getEstablishment() != null) {
            List<String> plan = jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    SELECT a.*, c.*, u.* FROM attendance a
                    LEFT JOIN client c ON c.id = a.client_id
                    LEFT JOIN base_user u ON u.id = c.id
                    WHERE a.professional_id = ? AND a.establishment_id = ? AND a.status IN ('SCHEDULED', 'LATE')
                    ORDER BY a.scheduled_time
                    """, String.class, pro.getId(), pro.getEstablishment().getId());
            out.put("waiting_queue_plan", plan);
        }
        log.info("[TestSeed] db-latency SELECT 1 media={} ms max={} ms ({} vezes)", total / runs, worst, runs);
        return ResponseEntity.ok(out);
    }
}
