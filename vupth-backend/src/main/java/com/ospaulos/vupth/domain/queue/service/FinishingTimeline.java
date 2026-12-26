package com.ospaulos.vupth.domain.queue.service;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * deixar-agindo (DEC-555): as finalizacoes que ainda vao ocupar o profissional. Cada uma comeca quando o tempo agindo acaba; se nessa
 * hora ele estiver atendendo, espera o atendimento terminar e vem antes do proximo. Quem percorre a fila chama {@link #drain} antes de
 * cada cliente e {@link #serve} ao atende-lo. Nao muda nenhuma entidade.
 */
public final class FinishingTimeline {

    /** Uma finalizacao a fazer: a partir de quando, e por quantos minutos. */
    record Pending(OffsetDateTime at, int minutes) {}

    private final List<Pending> pending = new ArrayList<>();

    private FinishingTimeline() {
    }

    public static FinishingTimeline empty() {
        return new FinishingTimeline();
    }

    /**
     * @param current o atendimento em curso; pode ser nulo
     * @param beside  os outros em aberto do profissional: valem quem esta agindo e quem a revisao do corrente pausou
     * @param freeAt  quando o profissional termina o que ja comecou ({@link QueueUtils#busyMinutes})
     */
    public static FinishingTimeline of(Attendance current, Collection<Attendance> beside, OffsetDateTime freeAt) {
        FinishingTimeline timeline = new FinishingTimeline();
        if (current != null) {
            timeline.addAfterApplication(current, freeAt);
        }
        for (Attendance a : beside == null ? List.<Attendance>of() : beside) {
            if (a.getStatus() == AttendanceStatus.PROCESSING) {
                timeline.add(a.getProcessingEndsAt() != null ? a.getProcessingEndsAt() : freeAt, a.getFinishingTotalMinutes());
            } else if (current != null && a != current && a.getStatus() == AttendanceStatus.PAUSED && current.isInReview()
                    && current.getId().equals(a.getPausedByReviewOf())) {
                timeline.addAfterApplication(a, freeAt);
            }
        }
        return timeline;
    }

    /** Em quem ja foi revisado, a finalizacao e o que resta do proprio atendimento: nao conta de novo. */
    private void addAfterApplication(Attendance a, OffsetDateTime applicationEnd) {
        if (a.getServiceMinutesBeforeReview() == null) {
            add(applicationEnd.plusMinutes(a.getActingMinutes()), a.getFinishingTotalMinutes());
        }
    }

    private void add(OffsetDateTime at, int minutes) {
        if (minutes > 0) {
            pending.add(new Pending(at, minutes));
        }
    }

    /** O cliente da fila comeca em {@code start}: a finalizacao dele entra depois da aplicacao e do tempo agindo. */
    public void serve(Attendance a, OffsetDateTime start) {
        add(start.plusMinutes((long) a.getOccupiedMinutes() + a.getActingMinutes()), a.getFinishingTotalMinutes());
    }

    /** Faz as finalizacoes ja vencidas em {@code cursor} e devolve quando o profissional fica livre. */
    public OffsetDateTime drain(OffsetDateTime cursor) {
        pending.sort(Comparator.comparing(Pending::at));
        while (!pending.isEmpty() && !pending.get(0).at().isAfter(cursor)) {
            cursor = cursor.plusMinutes(pending.remove(0).minutes());
        }
        return cursor;
    }

    /** Quando o profissional fica livre depois de atender {@code ahead}, na ordem, a partir de {@code start}. */
    public OffsetDateTime afterServing(List<Attendance> ahead, OffsetDateTime start) {
        OffsetDateTime cursor = drain(start);
        for (Attendance a : ahead) {
            serve(a, cursor);
            cursor = drain(cursor.plusMinutes(a.getOccupiedMinutes()));
        }
        return cursor;
    }

    /** As finalizacoes contadas a partir de {@code origin}, e nao de {@code freeAt}: a simulacao da fila comeca no zero. */
    List<Pending> relativeTo(OffsetDateTime freeAt, OffsetDateTime origin) {
        Duration shift = Duration.between(freeAt, origin);
        return pending.stream().map(p -> new Pending(p.at().plus(shift), p.minutes())).toList();
    }
}
