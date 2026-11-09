package com.ospaulos.vupth.domain.queue.vacancy.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Vaga aberta por queda brusca (DEC-191): o tempo livre que abriu na fila de um profissional, de {@code startsAt} (a previsao nova de
 * quem subiu) a {@code endsAt} (a previsao de antes da queda). Oferecida a todos que cabem; quem aceitar primeiro leva, decidido por
 * um UPDATE condicional no banco (so uma linha passa de OPEN para FILLED).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vacancy")
public class Vacancy {

    @Id
    private UUID id;

    @Column(name = "professional_id", nullable = false)
    private UUID professionalId;

    @Column(name = "establishment_id", nullable = false)
    private UUID establishmentId;

    /** Quem subiu na queda brusca: aceitar (o "ok") e ficar com a vaga. */
    @Column(name = "source_attendance_id", nullable = false)
    private UUID sourceAttendanceId;

    @Column(name = "starts_at", nullable = false)
    private OffsetDateTime startsAt;

    @Column(name = "ends_at", nullable = false)
    private OffsetDateTime endsAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private VacancyStatus status;

    @Column(name = "filled_by_client_id")
    private UUID filledByClientId;

    @Column(name = "filled_attendance_id")
    private UUID filledAttendanceId;

    /** O aceite veio de quem estava na fila: o buraco que ele deixa so fecha, sem nova oferta (sem cadeia). */
    @Column(name = "filled_from_queue", nullable = false)
    private boolean filledFromQueue;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "filled_at")
    private OffsetDateTime filledAt;

    /** Minutos livres que ainda restam (de agora, se ja comecou, ate o fim). */
    public long remainingMinutes(OffsetDateTime now) {
        OffsetDateTime from = startsAt.isAfter(now) ? startsAt : now;
        // arredonda ao minuto: a previsao nova nasce alguns ms depois da antiga e 39:59 nao pode virar 39
        return Math.max(0, Math.round(Duration.between(from, endsAt).getSeconds() / 60.0));
    }
}
