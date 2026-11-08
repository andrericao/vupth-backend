package com.ospaulos.vupth.domain.queue.vacancy.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A quem a vaga foi oferecida (DEC-191): quem perde recebe "vaga preenchida"; e a base das vagas oferecidas/aceitas/perdidas. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vacancy_notice")
public class VacancyNotice {

    @Id
    private UUID id;

    @Column(name = "vacancy_id", nullable = false)
    private UUID vacancyId;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    /** O atendimento na fila de quem recebeu, ou nulo (monitoramento). */
    @Column(name = "attendance_id")
    private UUID attendanceId;

    @Column(name = "watch_id")
    private UUID watchId;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    public VacancyNotice(UUID vacancyId, UUID clientId, UUID attendanceId, UUID watchId, OffsetDateTime createdAt) {
        this.id = UUID.randomUUID();
        this.vacancyId = vacancyId;
        this.clientId = clientId;
        this.attendanceId = attendanceId;
        this.watchId = watchId;
        this.createdAt = createdAt;
    }
}
