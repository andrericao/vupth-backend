package com.ospaulos.vupth.domain.pricepolicy.service;

import com.ospaulos.vupth.domain.pricepolicy.exception.PricePolicyException;
import com.ospaulos.vupth.domain.payment.PaymentAccountActivatedEvent;
import com.ospaulos.vupth.domain.pricepolicy.model.PriceChangeNotice;
import com.ospaulos.vupth.domain.pricepolicy.repository.PriceChangeNoticeRepository;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * aviso-de-preco-7-dias (DEC-414, substitui a DEC-100): o preco e recalculado sobre o que o profissional quer receber. So quem tem
 * conta de recebimento ativa (DEC-413) e algum preco que muda recebe o aviso, com a data X (7 dias). Ate X vale o preco de hoje; se
 * ele nao mudar o servico antes, o novo entra sozinho ({@link #applyDue}). Nada bloqueia a loja nem a fila.
 *
 * <p>O aviso comeca no dia em que a conta fica ativa ({@link #onAccountActive}); com taxas novas depois, o ADMIN publica
 * ({@link #publish}) e vale para quem ja tem conta ativa. O {@link #preview} mostra antes o que mudaria.</p>
 *
 * <p>Servico antigo, sem o "voce recebe" (DEC-415): o preco de hoje vira o que ele quer receber, e o do cliente e refeito pela regra.</p>
 */
@Slf4j
@Service
public class PricePolicyService {

    public static final int ACK_DAYS = 7;
    static final String DEFAULT_SUMMARY = "Os pagamentos passam a ser feitos pelo app. O preço para o cliente inclui as taxas, e você "
            + "continua recebendo o mesmo valor.";

    private final ServiceItemRepository items;
    private final JdbcTemplate jdbc;
    private final PushNotificationPublisher push;
    private final EmailSender mail;
    private final Clock clock;
    private final PriceChangeNoticeRepository notices;
    private final AsaasProperties asaas;

    @org.springframework.beans.factory.annotation.Autowired
    public PricePolicyService(ServiceItemRepository items, JdbcTemplate jdbc, PushNotificationPublisher push,
                              EmailSender mail, PriceChangeNoticeRepository notices, AsaasProperties asaas) {
        this(items, jdbc, push, mail, notices, asaas, Clock.systemUTC());
    }

    PricePolicyService(ServiceItemRepository items, JdbcTemplate jdbc, PushNotificationPublisher push, EmailSender mail,
                       PriceChangeNoticeRepository notices, AsaasProperties asaas, Clock clock) {
        this.items = items;
        this.jdbc = jdbc;
        this.push = push;
        this.mail = mail;
        this.notices = notices;
        this.asaas = asaas;
        this.clock = clock;
    }

    /** Um servico a reajustar: o preco novo, o que o profissional recebe e o digitado. */
    record Plan(ServiceItem item, BigDecimal newPrice, BigDecimal proReceives, BigDecimal basePrice, boolean legacy) {}

    public record Example(@JsonProperty("service_id") UUID serviceId, @JsonProperty("name") String name,
                          @JsonProperty("old_price") BigDecimal oldPrice, @JsonProperty("new_price") BigDecimal newPrice,
                          @JsonProperty("pro_receives") BigDecimal proReceives, @JsonProperty("legacy") boolean legacy) {}

    public record Preview(@JsonProperty("services_total") int servicesTotal,
                          @JsonProperty("services_to_update") int servicesToUpdate,
                          @JsonProperty("legacy_without_split") int legacyWithoutSplit,
                          @JsonProperty("skipped") int skipped,
                          @JsonProperty("professionals_to_notify") int professionalsToNotify,
                          @JsonProperty("examples") List<Example> examples) {}

    public record Published(@JsonProperty("version") int version, @JsonProperty("published_at") OffsetDateTime publishedAt,
                            @JsonProperty("services_updated") int servicesUpdated,
                            @JsonProperty("professionals_notified") int professionalsNotified) {}

    public record Status(Integer version, OffsetDateTime publishedAt, String summary, boolean acknowledged,
                         OffsetDateTime acknowledgedAt, OffsetDateTime noticedAt, OffsetDateTime deadlineAt,
                         Long daysLeft, boolean blocked, List<Change> changes) {}

    /** Um servico cujo preco muda na data {@code applies_at}. */
    public record Change(@JsonProperty("service_id") UUID serviceId, @JsonProperty("name") String name,
                         @JsonProperty("old_price") BigDecimal oldPrice, @JsonProperty("new_price") BigDecimal newPrice,
                         @JsonProperty("pro_receives") BigDecimal proReceives, @JsonProperty("applies_at") OffsetDateTime appliesAt) {}

    /** Quem pode ser avisado: conta de recebimento ativa, no modo do app, e algum servico. */
    private record Target(UUID id, String email) {}

    /** O que a publicacao mudaria agora, so nos servicos de quem tem conta ativa. Nao muda nada. */
    @Transactional(readOnly = true)
    public Preview preview() {
        int total = 0;
        int skipped = 0;
        int professionals = 0;
        List<Plan> plans = new ArrayList<>();
        for (Target target : targets()) {
            int before = plans.size();
            for (ServiceItem item : items.findByProfessionalId(target.id())) {
                total++;
                try {
                    Plan plan = plan(item);
                    if (plan != null) {
                        plans.add(plan);
                    }
                } catch (RuntimeException e) {
                    skipped++;
                }
            }
            if (plans.size() > before) {
                professionals++;
            }
        }
        List<Example> examples = plans.stream().limit(5)
                .map(p -> new Example(p.item().getId(), p.item().getCustomName(), p.item().getPrice(), p.newPrice(),
                        p.proReceives(), p.legacy())).toList();
        return new Preview(total, plans.size(), (int) plans.stream().filter(Plan::legacy).count(), skipped, professionals, examples);
    }

    /** Taxas novas: grava a politica e abre o prazo de quem tem conta ativa e algum preco que muda. Nenhum preco muda agora. */
    @Transactional
    public Published publish(String summary, UUID adminId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Integer last = jdbc.queryForObject("SELECT coalesce(max(version), 0) FROM price_policy", Integer.class);
        int version = (last == null ? 0 : last) + 1;
        int services = 0;
        List<Target> notified = new ArrayList<>();
        for (Target target : targets()) {
            int opened = openNotices(target.id(), version, now);
            if (opened > 0) {
                services += opened;
                notified.add(target);
                jdbc.update("INSERT INTO professional_price_ack (professional_id, policy_version, notified_at, deadline_at) "
                        + "VALUES (?, ?, ?, ?)", target.id(), version, ts(now), ts(now.plusDays(ACK_DAYS)));
            }
        }
        jdbc.update("INSERT INTO price_policy (version, published_at, summary, published_by, services_updated, "
                + "professionals_notified) VALUES (?, ?, ?, ?, ?, ?)",
                version, ts(now), summary.trim(), adminId, services, notified.size());
        notified.forEach(t -> notifyProfessional(t, version, now.plusDays(ACK_DAYS), summary.trim()));
        log.info("[PricePolicy] versao {} publicada — {} servico(s) a mudar, {} profissional(is) avisado(s)",
                version, services, notified.size());
        return new Published(version, now, services, notified.size());
    }

    /** A conta de recebimento ficou ativa: comeca o prazo dele, se algum preco muda. Nunca derruba a abertura da conta. */
    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAccountActive(PaymentAccountActivatedEvent event) {
        try {
            OffsetDateTime now = OffsetDateTime.now(clock);
            Target target = targets().stream().filter(t -> t.id().equals(event.professionalId())).findFirst().orElse(null);
            if (target != null && openNotices(target.id(), null, now) > 0) {
                notifyProfessional(target, 0, now.plusDays(ACK_DAYS), null);
            }
        } catch (RuntimeException e) {
            log.error("[PricePolicy] aviso da conta ativa falhou — professional={}: {}", event.professionalId(), e.getMessage(), e);
        }
    }

    /** Abre um aviso por servico que muda; devolve quantos. O aviso aberto com o mesmo preco fica como esta; com outro, e trocado. */
    private int openNotices(UUID professionalId, Integer version, OffsetDateTime now) {
        Map<UUID, PriceChangeNotice> open = new HashMap<>();
        notices.findOpen(professionalId).forEach(n -> open.put(n.getServiceItemId(), n));
        int opened = 0;
        for (ServiceItem item : items.findByProfessionalId(professionalId)) {
            Plan plan = safePlan(item);
            if (plan == null) {
                continue;
            }
            PriceChangeNotice old = open.get(item.getId());
            if (old != null) {
                if (old.getNewPrice().compareTo(plan.newPrice()) == 0) {
                    continue;
                }
                old.cancel(now);
                notices.saveAndFlush(old); // o banco so aceita um aberto por servico
            }
            notices.save(new PriceChangeNotice(item.getId(), professionalId, version, item.getPrice(), plan.newPrice(),
                    plan.proReceives(), now, now.plusDays(ACK_DAYS)));
            opened++;
        }
        return opened;
    }

    /**
     * Poe em vigor os avisos vencidos. O preco sai da situacao de agora: se ele mudou o servico nesses dias, vale o dele (o aviso e
     * cancelado). Atendimento ja marcado guarda o preco com que nasceu. Devolve quantos mudaram.
     */
    @Transactional
    public int applyDue() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        int applied = 0;
        for (PriceChangeNotice notice : notices.findDue(now)) {
            ServiceItem item = items.findById(notice.getServiceItemId()).orElse(null);
            Plan plan = item == null ? null : safePlan(item);
            if (plan == null) {
                notice.cancel(now);
            } else {
                item.reprice(plan.newPrice(), plan.proReceives(), plan.basePrice());
                item.setClientPrice(plan.newPrice());
                items.save(item);
                notice.applied(plan.newPrice(), plan.proReceives(), now);
                applied++;
            }
            notices.save(notice);
        }
        if (applied > 0) {
            log.info("[PricePolicy] {} preco(s) novo(s) em vigor", applied);
        }
        return applied;
    }

    /**
     * O aviso do profissional: os precos que vao mudar, com a data X. Sem nada a mudar, {@code changes} vem vazio e
     * {@code acknowledged}, verdadeiro. A versao e 0 quando o aviso veio da conta ativa e nenhuma politica foi publicada.
     */
    @Transactional(readOnly = true)
    public Status status(UUID professionalId) {
        Map<String, Object> policy = jdbc.queryForList(
                "SELECT version, published_at, summary FROM price_policy ORDER BY version DESC LIMIT 1").stream().findFirst().orElse(null);
        Integer version = policy == null ? null : ((Number) policy.get("version")).intValue();
        OffsetDateTime publishedAt = policy == null ? null : utc((Timestamp) policy.get("published_at"));
        String summary = policy == null ? null : (String) policy.get("summary");

        Map<UUID, ServiceItem> services = new HashMap<>();
        items.findByProfessionalId(professionalId).forEach(i -> services.put(i.getId(), i));
        List<PriceChangeNotice> open = new ArrayList<>();
        List<Change> changes = new ArrayList<>();
        for (PriceChangeNotice n : notices.findOpen(professionalId)) {
            ServiceItem item = services.get(n.getServiceItemId());
            Plan plan = item == null ? null : safePlan(item);
            if (plan != null) { // ele ja revisou o servico: sai da lista na hora
                open.add(n);
                changes.add(new Change(item.getId(), item.getCustomName(), item.getPrice(), plan.newPrice(), plan.proReceives(),
                        n.getAppliesAt()));
            }
        }
        if (open.isEmpty()) {
            return new Status(version, publishedAt, summary, true, null, null, null, null, false, List.of());
        }
        boolean read = open.stream().allMatch(n -> n.getReadAt() != null);
        OffsetDateTime readAt = read ? open.stream().map(PriceChangeNotice::getReadAt).max(Comparator.naturalOrder()).orElse(null) : null;
        OffsetDateTime noticedAt = open.stream().map(PriceChangeNotice::getNotifiedAt).min(Comparator.naturalOrder()).orElseThrow();
        OffsetDateTime deadline = open.get(0).getAppliesAt();
        long left = Math.max(0, java.time.Duration.between(OffsetDateTime.now(clock), deadline).toDays());
        return new Status(version == null ? 0 : version, publishedAt, summary == null ? DEFAULT_SUMMARY : summary, read, readAt,
                noticedAt, deadline, left, false, changes);
    }

    /** Ele leu o aviso. So registra: o preco novo entra na data X do mesmo jeito. */
    @Transactional
    public Status acknowledge(UUID professionalId, int version) {
        Integer exists = version == 0 ? Integer.valueOf(1)
                : jdbc.queryForObject("SELECT count(*) FROM price_policy WHERE version = ?", Integer.class, version);
        if (exists == null || exists == 0) {
            throw PricePolicyException.notFound();
        }
        List<PriceChangeNotice> open = notices.findOpen(professionalId);
        if (open.isEmpty()) {
            throw PricePolicyException.nothingToAck();
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        open.forEach(n -> n.read(now));
        notices.saveAll(open);
        jdbc.update("UPDATE professional_price_ack SET acknowledged_at = ? WHERE professional_id = ? AND acknowledged_at IS NULL",
                ts(now), professionalId);
        return status(professionalId);
    }

    public record Version(@JsonProperty("version") int version, @JsonProperty("published_at") OffsetDateTime publishedAt,
                          @JsonProperty("summary") String summary, @JsonProperty("services_updated") int servicesUpdated,
                          @JsonProperty("professionals_notified") int professionalsNotified,
                          @JsonProperty("acknowledged") long acknowledged, @JsonProperty("pending") long pending) {}

    /** As politicas publicadas, da mais nova para a mais antiga, com quantos ja registraram a ciencia. */
    @Transactional(readOnly = true)
    public List<Version> history() {
        return jdbc.query("""
                SELECT p.version, p.published_at, p.summary, p.services_updated, p.professionals_notified,
                       (SELECT count(*) FROM professional_price_ack a WHERE a.policy_version = p.version
                           AND a.acknowledged_at IS NOT NULL) AS acknowledged,
                       (SELECT count(*) FROM professional_price_ack a WHERE a.policy_version = p.version
                           AND a.acknowledged_at IS NULL) AS pending
                  FROM price_policy p ORDER BY p.version DESC
                """, (rs, i) -> new Version(rs.getInt("version"), utc(rs.getTimestamp("published_at")), rs.getString("summary"),
                rs.getInt("services_updated"), rs.getInt("professionals_notified"), rs.getLong("acknowledged"),
                rs.getLong("pending")));
    }

    /** O reajuste de um servico, ou {@code null} se ja esta na regra de agora. */
    Plan plan(ServiceItem item) {
        if (item.getPrice() == null || item.getPrice().signum() <= 0) {
            return null;
        }
        BigDecimal price = item.getPrice().setScale(2, RoundingMode.HALF_UP);
        boolean legacy = item.getProReceives() == null || item.getBasePrice() == null;
        BigDecimal pro = legacy ? price : item.getProReceives();
        BigDecimal base = legacy ? price : item.getBasePrice();
        BigDecimal expected = PriceSplit.clientPriceFor(pro);
        if (!legacy && expected.compareTo(price) == 0) {
            return null;
        }
        return new Plan(item, expected, pro, base, legacy);
    }

    /** O servico fora da regra (preco invalido) nao entra no aviso. */
    private Plan safePlan(ServiceItem item) {
        try {
            return plan(item);
        } catch (RuntimeException e) {
            log.warn("[PricePolicy] servico {} fora da regra, pulado: {}", item.getId(), e.getMessage());
            return null;
        }
    }

    private List<Target> targets() {
        return jdbc.queryForList("""
                SELECT u.id AS id, u.email AS email
                  FROM payment_account a JOIN base_user u ON u.id = a.user_id
                 WHERE a.status = 'ACTIVE' AND a.mode = ? AND u.deleted_at IS NULL
                   AND EXISTS (SELECT 1 FROM service_item i WHERE i.professional_id = u.id AND i.removed_at IS NULL)
                """, asaas.mode()).stream().map(r -> new Target((UUID) r.get("id"), (String) r.get("email"))).toList();
    }

    private void notifyProfessional(Target target, int version, OffsetDateTime appliesAt, String summary) {
        String day = BusinessClock.dateAt(appliesAt).format(DateTimeFormatter.ofPattern("dd/MM"));
        String body = "O preço de alguns dos seus serviços muda em " + day + ". Você continua recebendo o mesmo valor. Leia os Termos e "
                + "revise os valores; se você não mudar nada, os novos preços entram sozinhos.";
        try {
            push.notifyUser(target.id(), "Seus preços vão mudar em " + day, body,
                    Map.of("type", "PRICE_POLICY", "policyVersion", String.valueOf(version)));
        } catch (RuntimeException e) {
            log.warn("[PricePolicy] push nao saiu para {}: {}", target.id(), e.getMessage());
        }
        if (target.email() != null && !target.email().isBlank()) {
            try {
                mail.send(target.email(), "VUPTH: seus preços vão mudar em " + day,
                        body + (summary == null ? "" : "\n\nResumo:\n" + summary)
                                + "\n\nAbra o app do parceiro para ver os preços, um por um.");
            } catch (RuntimeException e) {
                log.warn("[PricePolicy] e-mail nao saiu para {}: {}", target.id(), e.getMessage());
            }
        }
    }

    private static Timestamp ts(OffsetDateTime at) {
        return Timestamp.from(at.toInstant());
    }

    static OffsetDateTime utc(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }
}
