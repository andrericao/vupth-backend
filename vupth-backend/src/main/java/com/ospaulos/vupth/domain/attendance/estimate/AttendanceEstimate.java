package com.ospaulos.vupth.domain.attendance.estimate;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * guardar-dados-do-painel (Andre, 08/11): cada previsao de inicio que o atendimento teve enquanto esperava. O {@code scheduled_time} so
 * guarda a ultima; com esta linha o painel mede a precisao da previsao (previsto ao longo da espera x inicio real).
 */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "attendance_estimate")
public class AttendanceEstimate {

    @Id
    private UUID id;

    @Column(name = "attendance_id", nullable = false)
    private UUID attendanceId;

    @Column(name = "estimated_start", nullable = false)
    private OffsetDateTime estimatedStart;

    @Column(name = "recorded_at", nullable = false)
    private OffsetDateTime recordedAt;

    public AttendanceEstimate(UUID attendanceId, OffsetDateTime estimatedStart, OffsetDateTime recordedAt) {
        this.id = UUID.randomUUID();
        this.attendanceId = attendanceId;
        this.estimatedStart = estimatedStart;
        this.recordedAt = recordedAt;
    }
}
