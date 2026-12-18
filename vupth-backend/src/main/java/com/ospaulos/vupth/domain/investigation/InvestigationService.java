package com.ospaulos.vupth.domain.investigation;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.ShowcasePage;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.shared.PeriodTooLongException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEvent;
import com.ospaulos.vupth.infrastructure.asaas.AsaasEventRepository;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * eventos-para-investigar (DEC-416): o que e realmente estranho nos pagamentos do Asaas, para o ADMIN olhar. So lista, sem alerta e sem
 * corrigir nada. Sai dos avisos que o webhook ja guarda e do atendimento da cobranca; gravado, so o "marcar como resolvido". Uma
 * ocorrencia = um tipo numa cobranca, com a data do primeiro aviso.
 */
@Service
@RequiredArgsConstructor
public class InvestigationService {

    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 366;

    public enum Type {
        SPLIT_CANCELED("O Asaas cancelou a parte do profissional: o valor ficou na conta do app."),
        SPLIT_BLOCKED("O Asaas bloqueou a cobrança: a parte do profissional passou do valor líquido."),
        CHARGE_WITHOUT_SPLIT("Paga pelo app sem a parte do profissional: o valor ficou na conta do app."),
        PAID_TWICE("Paga à mão e também pelo Asaas, e o estorno não saiu."),
        CHARGEBACK("O cliente contestou o pagamento no banco.");

        private final String reason;

        Type(String reason) {
            this.reason = reason;
        }
    }

    public enum Status { OPEN, RESOLVED }

    /** Os avisos que ja sao a ocorrencia, sem olhar o atendimento. */
    private static final Map<String, Type> BY_EVENT = Map.of(
            "PAYMENT_SPLIT_CANCELLED", Type.SPLIT_CANCELED,
            "PAYMENT_SPLIT_DIVERGENCE_BLOCK", Type.SPLIT_BLOCKED,
            "PAYMENT_CHARGEBACK_REQUESTED", Type.CHARGEBACK);
    static final Set<String> PAID_EVENTS = Set.of("PAYMENT_RECEIVED", "PAYMENT_CONFIRMED");

    private final AsaasEventRepository events;
    private final AttendanceRepository attendances;
    private final InvestigationResolutionRepository resolutions;

    /** {@code amount}: o valor da cobranca; {@code professionalAmount}: a parte do profissional nela, quando o app a gravou. */
    public record Item(
            @JsonProperty("type") Type type,
            @JsonProperty("date") OffsetDateTime date,
            @JsonProperty("reason") String reason,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("professional_amount") BigDecimal professionalAmount,
            @JsonProperty("professional_id") UUID professionalId,
            @JsonProperty("professional_name") String professionalName,
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("payment_id") String paymentId,
            @JsonProperty("status") Status status,
            @JsonProperty("resolved_at") OffsetDateTime resolvedAt,
            @JsonProperty("resolved_by") UUID resolvedBy,
            @JsonProperty("note") String note) {
    }

    public record Page(
            @JsonProperty("from") LocalDate from,
            @JsonProperty("to") LocalDate to,
            @JsonProperty("page") int page,
            @JsonProperty("size") int size,
            @JsonProperty("total") int total,
            @JsonProperty("items") List<Item> items) {
    }

    /** Dias inclusivos, no fuso da loja; sem datas, os ultimos 30. Da mais nova a mais antiga. */
    @Transactional(readOnly = true)
    public Page list(LocalDate fromDay, LocalDate toDay, Type type, Status status, Integer page, Integer size) {
        LocalDate to = toDay != null ? toDay : BusinessClock.today();
        LocalDate from = fromDay != null ? fromDay : to.minusDays(DEFAULT_DAYS - 1L);
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("O começo do período é depois do fim.");
        }
        if (from.plusDays(MAX_DAYS).isBefore(to.plusDays(1))) {
            throw new PeriodTooLongException("A lista aceita até " + MAX_DAYS + " dias.");
        }
        ShowcasePage pg = ShowcasePage.from(page == null ? 0 : page, size);
        List<Item> all = occurrences(BusinessClock.startOfDay(from), BusinessClock.endOfDayExclusive(to)).stream()
                .filter(i -> type == null || i.type() == type)
                .filter(i -> status == null || i.status() == status)
                .sorted(Comparator.comparing(Item::date).reversed())
                .toList();
        return new Page(from, to, pg.page(), pg.size(), all.size(), pg.slice(all));
    }

    /** Marca a ocorrencia como resolvida. De novo e idempotente: vale a primeira marcacao. */
    @Transactional
    public Item resolve(Type type, String paymentId, String note, UUID adminId) {
        Item item = occurrencesOf(paymentId).stream().filter(i -> i.type() == type).findFirst()
                .orElseThrow(() -> new AsaasException(HttpStatus.NOT_FOUND, "INVESTIGATION_NOT_FOUND", "Ocorrência não encontrada."));
        if (item.status() == Status.RESOLVED) {
            return item;
        }
        String text = note == null || note.isBlank() ? null : note.trim();
        InvestigationResolution saved = resolutions.saveAndFlush(
                new InvestigationResolution(type.name(), paymentId, text, adminId, OffsetDateTime.now()));
        return withResolution(item, saved);
    }

    private List<Item> occurrences(OffsetDateTime from, OffsetDateTime to) {
        return build(events.findByEventInAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(BY_EVENT.keySet(), from, to),
                events.findStrangePaid(PAID_EVENTS, from, to));
    }

    private List<Item> occurrencesOf(String paymentId) {
        List<AsaasEvent> all = events.findByPaymentIdOrderByReceivedAtAsc(paymentId);
        return build(all.stream().filter(e -> BY_EVENT.containsKey(e.getEvent())).toList(),
                all.stream().filter(e -> PAID_EVENTS.contains(e.getEvent())).toList());
    }

    private List<Item> build(List<AsaasEvent> direct, List<AsaasEvent> paid) {
        List<AsaasEvent> both = new ArrayList<>(direct);
        both.addAll(paid);
        Map<UUID, Attendance> known = new HashMap<>();
        List<UUID> ids = both.stream().map(e -> uuid(e.getExternalReference())).filter(Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            attendances.findAllById(ids).forEach(a -> known.put(a.getId(), a));
        }
        Map<String, Item> items = new LinkedHashMap<>(); // a primeira de cada tipo + cobranca
        for (AsaasEvent e : direct) {
            if (e.getPaymentId() != null) {
                add(items, BY_EVENT.get(e.getEvent()), e, known.get(uuid(e.getExternalReference())));
            }
        }
        for (AsaasEvent e : paid) {
            Attendance a = known.get(uuid(e.getExternalReference()));
            Type type = a == null || !Objects.equals(a.getAsaasPaymentId(), e.getPaymentId()) ? null : strange(a);
            if (type != null) {
                add(items, type, e, a);
            }
        }
        if (items.isEmpty()) {
            return List.of();
        }
        Map<String, InvestigationResolution> done = resolutions.findByPaymentIdIn(
                        items.values().stream().map(Item::paymentId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(r -> r.getType() + ":" + r.getPaymentId(), r -> r));
        return items.entrySet().stream()
                .map(i -> done.containsKey(i.getKey()) ? withResolution(i.getValue(), done.get(i.getKey())) : i.getValue())
                .toList();
    }

    /** A cobranca foi paga no Asaas; o que ha de estranho no atendimento dela, ou {@code null}. Estornada: nada a investigar. */
    private static Type strange(Attendance a) {
        boolean refunded = a.getRefundedAt() != null || (a.getAsaasStatus() != null && a.getAsaasStatus().startsWith("REFUND"));
        if (refunded) {
            return null;
        }
        if (a.getPaymentMarkedBy() != null) {
            return Type.PAID_TWICE;
        }
        return a.getAsaasSplitAmount() == null || a.getAsaasSplitAmount().signum() == 0 ? Type.CHARGE_WITHOUT_SPLIT : null;
    }

    private static void add(Map<String, Item> items, Type type, AsaasEvent e, Attendance a) {
        BigDecimal split = a == null ? null : a.getAsaasSplitAmount();
        items.putIfAbsent(type.name() + ":" + e.getPaymentId(), new Item(type, e.getReceivedAt(), type.reason, e.getValue(),
                split != null && split.signum() > 0 ? split : null,
                a == null || a.getProfessional() == null ? null : a.getProfessional().getId(),
                a == null || a.getProfessional() == null ? null : a.getProfessional().getName(),
                a == null ? null : a.getId(), e.getPaymentId(), Status.OPEN, null, null, null));
    }

    private static Item withResolution(Item i, InvestigationResolution r) {
        return new Item(i.type(), i.date(), i.reason(), i.amount(), i.professionalAmount(), i.professionalId(), i.professionalName(),
                i.attendanceId(), i.paymentId(), Status.RESOLVED, r.getResolvedAt(), r.getResolvedBy(), r.getNote());
    }

    private static UUID uuid(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException notAnAttendance) {
            return null; // cobranca de teste do ADMIN, sem atendimento
        }
    }
}
