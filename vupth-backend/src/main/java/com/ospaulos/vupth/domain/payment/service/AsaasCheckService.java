package com.ospaulos.vupth.domain.payment.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.payment.PaymentStatus;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.shared.PeriodTooLongException;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient.Movement;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient.RemoteCharge;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * conferencia-do-asaas (DEC-407/408): le o que o Asaas tem e compara com o que o app calculou, cobranca a cobranca e no extrato da
 * conta do app. <b>So leitura</b>: nao grava, nao corrige e nao move dinheiro. Usa so a chave do app (a da subconta nao e guardada),
 * entao nao ve o saldo da carteira do profissional.
 */
@Service
@RequiredArgsConstructor
public class AsaasCheckService {

    static final int MAX_DAYS = 31;
    private static final Set<String> PAID = Set.of("RECEIVED", "CONFIRMED");

    private final AsaasClient asaas;
    private final PaymentGatewayService gateway;
    private final AttendanceRepository attendances;
    private final ClientPenaltyEventRepository penalties;
    private final ProfessionalDebtRepository debts;

    /** O que nao bateu. Uma cobranca pode ter mais de um. */
    public enum Issue {
        /** O valor cobrado no Asaas nao e o que o app calcula. */
        VALUE_DIFFERS,
        /** O que o Asaas manda ao profissional nao e o que o app gravou. */
        SPLIT_DIFFERS,
        /** A parte do profissional ficou inteira na conta do app. */
        NO_SPLIT,
        /** O Asaas cancelou, bloqueou ou estornou o split de uma cobranca paga. */
        SPLIT_LOST,
        /** Pago no Asaas, e o app ainda mostra em aberto. */
        PAID_ONLY_IN_ASAAS,
        /** O app deu por pago pelo Asaas, e o Asaas nao confirma. */
        PAID_ONLY_IN_APP,
        /** O "Recebi" foi dado a mao e a cobranca do Asaas tambem foi paga. */
        PAID_TWICE,
        /** Cobranca paga no Asaas que nao e de nenhum atendimento. */
        UNKNOWN_CHARGE
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Row(
            @JsonProperty("payment_id") String paymentId,
            @JsonProperty("attendance_id") UUID attendanceId,
            @JsonProperty("asaas_status") String asaasStatus,
            @JsonProperty("asaas_value") BigDecimal asaasValue,
            @JsonProperty("app_value") BigDecimal appValue,
            @JsonProperty("asaas_split") BigDecimal asaasSplit,
            @JsonProperty("app_split") BigDecimal appSplit,
            @JsonProperty("issues") List<Issue> issues) {
    }

    /**
     * A conta do app no periodo. {@code expectedFromCharges}: o que o app espera que fique (cobrado − parte do profissional − tarifa do
     * Asaas). {@code statementFromCharges}: o que o extrato mostra dessas cobrancas. {@code otherMovements}: o resto (saques,
     * depositos, outras tarifas), por tipo.
     */
    public record Account(
            @JsonProperty("balance_now") BigDecimal balanceNow,
            @JsonProperty("expected_from_charges") BigDecimal expectedFromCharges,
            @JsonProperty("statement_from_charges") BigDecimal statementFromCharges,
            @JsonProperty("difference") BigDecimal difference,
            @JsonProperty("other_movements") Map<String, BigDecimal> otherMovements) {
    }

    public record Report(
            @JsonProperty("from") LocalDate from,
            @JsonProperty("to") LocalDate to,
            @JsonProperty("mode") String mode,
            @JsonProperty("matches") boolean matches,
            @JsonProperty("truncated") boolean truncated,
            @JsonProperty("charges_checked") int chargesChecked,
            @JsonProperty("charged_total") BigDecimal chargedTotal,
            @JsonProperty("asaas_fee_total") BigDecimal asaasFeeTotal,
            @JsonProperty("to_professionals_total") BigDecimal toProfessionalsTotal,
            @JsonProperty("account") Account account,
            @JsonProperty("differences") List<Row> differences) {
    }

    /** Os dias sao inclusivos, no fuso da loja; sem datas, os ultimos 7 dias. */
    public Report check(LocalDate fromDay, LocalDate toDay) {
        LocalDate to = toDay != null ? toDay : BusinessClock.today();
        LocalDate from = fromDay != null ? fromDay : to.minusDays(6);
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("O começo do período é depois do fim.");
        }
        if (from.plusDays(MAX_DAYS).isBefore(to.plusDays(1))) {
            throw new PeriodTooLongException("A conferência aceita até " + MAX_DAYS + " dias.");
        }
        AsaasClient.Listing<RemoteCharge> listed = asaas.chargesPaidBetween(from, to);
        AsaasClient.Listing<Movement> statement = asaas.statement(from, to);
        BigDecimal balance = asaas.balance();

        Map<String, RemoteCharge> charges = new LinkedHashMap<>();
        listed.items().stream().filter(c -> PAID.contains(c.status())).forEach(c -> charges.put(c.id(), c));
        Map<UUID, Attendance> known = new HashMap<>();
        attendances.findAllById(charges.values().stream().map(AsaasCheckService::attendanceId).filter(java.util.Objects::nonNull)
                .distinct().toList()).forEach(a -> known.put(a.getId(), a));
        // o que o app deu por pago e nao veio na lista (a virada do dia, por exemplo): pergunta ao Asaas uma a uma
        List<Attendance> onlyInApp = attendances.findPaidByAsaas(gateway.mode(), BusinessClock.startOfDay(from),
                BusinessClock.endOfDayExclusive(to)).stream().filter(a -> !charges.containsKey(a.getAsaasPaymentId())).toList();
        onlyInApp.forEach(a -> known.put(a.getId(), a));
        Map<UUID, BigDecimal> fines = fines(known.keySet());
        Map<UUID, BigDecimal> abated = abated(known.keySet());

        List<Row> rows = new ArrayList<>();
        BigDecimal charged = BigDecimal.ZERO;
        BigDecimal fee = BigDecimal.ZERO;
        BigDecimal toProfessionals = BigDecimal.ZERO;
        BigDecimal expected = BigDecimal.ZERO;
        for (RemoteCharge charge : charges.values()) {
            Attendance attendance = known.get(attendanceId(charge));
            Row row = compare(charge, attendance, fines, abated);
            rows.add(row);
            BigDecimal chargeFee = charge.value().subtract(charge.netValue());
            charged = charged.add(charge.value());
            fee = fee.add(chargeFee);
            toProfessionals = toProfessionals.add(charge.splitAmount());
            expected = expected.add(attendance == null ? charge.netValue().subtract(charge.splitAmount())
                    : row.appValue().subtract(row.appSplit()).subtract(chargeFee));
        }
        for (Attendance attendance : onlyInApp) {
            RemoteCharge charge = asaas.findCharge(attendance.getAsaasPaymentId()).orElse(null);
            boolean paid = charge != null && PAID.contains(charge.status());
            // paga no Asaas em outro dia: confere os valores, sem somar neste periodo
            rows.add(paid ? compare(charge, attendance, fines, abated)
                    : new Row(attendance.getAsaasPaymentId(), attendance.getId(), charge == null ? null : charge.status(),
                            charge == null ? null : charge.value(), appValue(attendance, fines), null, appSplit(attendance, abated),
                            List.of(Issue.PAID_ONLY_IN_APP)));
        }

        BigDecimal fromCharges = BigDecimal.ZERO;
        Map<String, BigDecimal> others = new TreeMap<>();
        for (Movement movement : statement.items()) {
            if (movement.ofCharge()) {
                fromCharges = fromCharges.add(movement.value());
            } else {
                others.merge(String.valueOf(movement.type()), movement.value(), BigDecimal::add);
            }
        }
        BigDecimal difference = fromCharges.subtract(expected);
        List<Row> differences = rows.stream().filter(r -> !r.issues().isEmpty()).toList();
        boolean truncated = listed.truncated() || statement.truncated();
        return new Report(from, to, gateway.mode(), !truncated && differences.isEmpty() && difference.signum() == 0, truncated,
                rows.size(), charged, fee, toProfessionals, new Account(balance, expected, fromCharges, difference, others), differences);
    }

    private Row compare(RemoteCharge charge, Attendance attendance, Map<UUID, BigDecimal> fines, Map<UUID, BigDecimal> abated) {
        if (attendance == null) {
            return new Row(charge.id(), null, charge.status(), charge.value(), null, charge.splitAmount(), null,
                    List.of(Issue.UNKNOWN_CHARGE));
        }
        BigDecimal value = appValue(attendance, fines);
        BigDecimal split = appSplit(attendance, abated);
        List<Issue> issues = new ArrayList<>();
        if (attendance.getEffectivePaymentStatus() != PaymentStatus.PAID) {
            issues.add(Issue.PAID_ONLY_IN_ASAAS);
        } else if (attendance.getPaymentMarkedBy() != null) {
            issues.add(Issue.PAID_TWICE);
        }
        if (charge.value().compareTo(value) != 0) {
            issues.add(Issue.VALUE_DIFFERS);
        }
        if (charge.splitLost()) {
            issues.add(Issue.SPLIT_LOST);
        } else if (charge.splitAmount().compareTo(split) != 0) {
            issues.add(Issue.SPLIT_DIFFERS);
        }
        boolean allAbated = abated.getOrDefault(attendance.getId(), BigDecimal.ZERO).signum() > 0;
        if (charge.splitAmount().signum() == 0 && !charge.splitLost() && !allAbated) {
            issues.add(Issue.NO_SPLIT);
        }
        return new Row(charge.id(), attendance.getId(), charge.status(), charge.value(), value, charge.splitAmount(), split, issues);
    }

    /** O que o app manda cobrar: o servico com o desconto, o adicional do encaixe e as multas que foram junto. */
    private static BigDecimal appValue(Attendance attendance, Map<UUID, BigDecimal> fines) {
        return attendance.getAmountDue().add(fines.getOrDefault(attendance.getId(), BigDecimal.ZERO));
    }

    /** O split que foi na cobranca: o gravado (antes do abatimento) menos o que abateu a divida. */
    private static BigDecimal appSplit(Attendance attendance, Map<UUID, BigDecimal> abated) {
        BigDecimal split = attendance.getAsaasSplitAmount() == null ? BigDecimal.ZERO : attendance.getAsaasSplitAmount();
        return split.subtract(abated.getOrDefault(attendance.getId(), BigDecimal.ZERO));
    }

    private Map<UUID, BigDecimal> fines(Set<UUID> ids) {
        Map<UUID, BigDecimal> sums = new HashMap<>();
        if (!ids.isEmpty()) {
            penalties.findByChargedAttendanceIdInOrderByCreatedAtAsc(ids).stream().filter(p -> p.getAmount() != null)
                    .forEach(p -> sums.merge(p.getChargedAttendanceId(), p.getAmount(), BigDecimal::add));
        }
        return sums;
    }

    private Map<UUID, BigDecimal> abated(Set<UUID> ids) {
        Map<UUID, BigDecimal> sums = new HashMap<>();
        if (!ids.isEmpty()) {
            debts.findByAttendanceIdIn(ids).stream().filter(d -> d.getOrigin() == DebtOrigin.ABATEMENT)
                    .forEach(d -> sums.merge(d.getAttendanceId(), d.getAmount().negate(), BigDecimal::add));
        }
        return sums;
    }

    private static UUID attendanceId(RemoteCharge charge) {
        try {
            return charge.externalReference() == null ? null : UUID.fromString(charge.externalReference());
        } catch (IllegalArgumentException notAnAttendance) {
            return null;
        }
    }
}
