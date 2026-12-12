package com.ospaulos.vupth.domain.attendance.penalty;

import com.ospaulos.vupth.domain.attendance.model.Attendance;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Multa ao cancelar o agendamento (DEC-211 e DEC-314, CLI-30): as mesmas regras da saida da fila
 * ({@link ExitPenaltyRule}), com a regua no horario do agendamento.
 *
 * <ul>
 *   <li><b>Aceite:</b> o agendamento (INTENTION) so existe depois do aceite — o pedido de corte aceito ou a
 *       marcacao na agenda liberada. O pedido ainda sem resposta nao e agendamento e cancela de graca.</li>
 *   <li><b>Tolerancia (D13):</b> contada do aceite ({@code createdAt}), pelo tempo que faltava naquela hora:
 *       30 min ou menos, 5 min; acima disso, 10 min.</li>
 *   <li><b>Valor:</b> pelo tempo que falta agora ate o horario — a estimativa congelada
 *       ({@code scheduledTime}) ou, sem ela, o horario pedido. 1h ou mais, nada; abaixo, R$ 3,00;
 *       30 min ou menos, R$ 5,00.</li>
 * </ul>
 *
 * <p>Funcao pura: as isencoes que dependem do cliente (primeiro atendimento, DEC-104) ficam com quem chama.
 */
public final class IntentionCancelPenalty {

    private IntentionCancelPenalty() {
    }

    /** O horario que o app mostra: a estimativa congelada, senao o pedido. */
    public static OffsetDateTime slot(Attendance attendance) {
        return attendance.getScheduledTime() != null ? attendance.getScheduledTime() : attendance.getDesiredTime();
    }

    /** Ate quando cancelar e de graca (D13), contado do aceite. Nulo sem horario ou sem data de aceite. */
    public static OffsetDateTime toleranceUntil(Attendance attendance) {
        OffsetDateTime slot = slot(attendance);
        OffsetDateTime acceptedAt = attendance.getCreatedAt();
        if (slot == null || acceptedAt == null) {
            return null;
        }
        return ExitPenaltyRule.toleranceUntil(acceptedAt, minutesBetween(acceptedAt, slot));
    }

    /** Minutos que faltam agora para o horario (0 se ja passou). */
    public static int remainingMinutes(Attendance attendance, OffsetDateTime now) {
        OffsetDateTime slot = slot(attendance);
        return slot == null ? Integer.MAX_VALUE : minutesBetween(now, slot);
    }

    /** Quanto custa cancelar agora, sem as isencoes do cliente. */
    public static BigDecimal amount(Attendance attendance, OffsetDateTime now) {
        if (slot(attendance) == null) {
            return ExitPenaltyRule.NO_PENALTY;
        }
        return ExitPenaltyRule.exitPenalty(now, toleranceUntil(attendance), remainingMinutes(attendance, now));
    }

    private static int minutesBetween(OffsetDateTime from, OffsetDateTime to) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, Duration.between(from, to).toMinutes()));
    }
}
