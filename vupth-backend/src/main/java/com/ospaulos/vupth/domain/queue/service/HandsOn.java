package com.ospaulos.vupth.domain.queue.service;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.queue.service.QueueUtils.AgendaSlot;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

/**
 * deixar-agindo (DEC-540, DEC-555): o que um atendimento toma da agenda do profissional. A aplicacao no comeco, a finalizacao no fim, e
 * no meio o tempo agindo, livre para outro cliente. No servico comum e um pedaco so.
 */
public record HandsOn(int application, int acting, int finishing) {

    public static HandsOn of(Attendance a) {
        return new HandsOn(a.getOccupiedMinutes(), a.getActingMinutes(), a.getFinishingTotalMinutes());
    }

    public static HandsOn of(List<ServiceItem> items) {
        int application = Attendance.occupiedMinutes(items);
        int finishing = Attendance.finishingMinutes(items);
        int total = items == null ? 0 : items.stream().filter(java.util.Objects::nonNull)
                .mapToInt(i -> i.getEstimatedMinutes() != null ? i.getEstimatedMinutes() : 0).sum();
        return new HandsOn(application, Math.max(0, total - application - finishing), finishing);
    }

    /** Um pedaco so. */
    public static HandsOn common(int minutes) {
        return new HandsOn(minutes, 0, 0);
    }

    /** Os horarios ocupados, com o inicio em {@code start}. */
    public List<AgendaSlot> at(OffsetDateTime start) {
        AgendaSlot first = new AgendaSlot(start, application);
        return finishing <= 0 ? List.of(first)
                : List.of(first, new AgendaSlot(start.plusMinutes(untilFinishing()), finishing));
    }

    public boolean collides(OffsetDateTime start, List<AgendaSlot> busy) {
        return at(start).stream().anyMatch(mine -> busy.stream().anyMatch(b ->
                QueueUtils.overlaps(b.start(), b.durationMinutes(), mine.start(), mine.durationMinutes())));
    }

    /** Os inicios depois de {@code from} em que nada cruza: a aplicacao ou a finalizacao encosta no fim de um ocupado. */
    Stream<OffsetDateTime> startsAfter(OffsetDateTime from, List<AgendaSlot> busy) {
        return busy.stream()
                .map(b -> b.start().plusMinutes(Math.max(1, b.durationMinutes())))
                .flatMap(end -> finishing > 0 ? Stream.of(end, end.minusMinutes(untilFinishing())) : Stream.of(end))
                .filter(t -> t.isAfter(from) && !collides(t, busy));
    }

    private long untilFinishing() {
        return (long) application + acting;
    }
}
