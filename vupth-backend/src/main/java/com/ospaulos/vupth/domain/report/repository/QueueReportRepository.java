package com.ospaulos.vupth.domain.report.repository;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * dados-da-fila-no-relatorio (DEC-310): leituras em colunas soltas (sem carregar o atendimento inteiro) do que a fila guarda
 * desde o guardar-dados-do-painel (migracao 083): a saida da fila, a resposta a queda brusca e o historico da previsao.
 */
public interface QueueReportRepository extends Repository<Attendance, UUID> {

    /** Uma saida da fila sem atendimento: o estado diz quem tirou (CANCELLED = o cliente, REMOVED = o profissional). */
    record LeftRow(UUID attendanceId, AttendanceStatus status, OffsetDateTime joinedAt, OffsetDateTime leftAt,
                   OffsetDateTime expectedStart, Integer position) {
    }

    /** Uma previsao registrada de um atendimento finalizado, com o inicio real dele. */
    record EstimateRow(UUID attendanceId, OffsetDateTime estimatedStart, OffsetDateTime startedAt) {
    }

    @Query("""
        SELECT new com.ospaulos.vupth.domain.report.repository.QueueReportRepository$LeftRow(
               a.id, a.status, a.createdAt, a.leftAt, a.leftExpectedStart, a.leftPosition)
        FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.leftAt >= :dateFrom AND a.leftAt < :dateTo
        ORDER BY a.leftAt DESC
    """)
    List<LeftRow> findLeft(@Param("professionalId") UUID professionalId,
                           @Param("dateFrom") OffsetDateTime dateFrom, @Param("dateTo") OffsetDateTime dateTo);

    /** A resposta de cada queda brusca do periodo (nula = o cliente nao respondeu). */
    @Query("""
        SELECT a.suddenDropResponse FROM Attendance a
        WHERE a.professional.id = :professionalId
          AND a.suddenDropAt >= :dateFrom AND a.suddenDropAt < :dateTo
    """)
    List<String> findSuddenDropResponses(@Param("professionalId") UUID professionalId,
                                         @Param("dateFrom") OffsetDateTime dateFrom, @Param("dateTo") OffsetDateTime dateTo);

    /** O historico da previsao dos atendimentos finalizados que comecaram no periodo, em ordem de registro. */
    @Query("""
        SELECT new com.ospaulos.vupth.domain.report.repository.QueueReportRepository$EstimateRow(
               e.attendanceId, e.estimatedStart, a.startTime)
        FROM com.ospaulos.vupth.domain.attendance.estimate.AttendanceEstimate e, Attendance a
        WHERE a.id = e.attendanceId
          AND a.professional.id = :professionalId
          AND a.status = com.ospaulos.vupth.domain.attendance.AttendanceStatus.FINISHED
          AND a.startTime >= :dateFrom AND a.startTime < :dateTo
        ORDER BY e.attendanceId, e.recordedAt
    """)
    List<EstimateRow> findEstimatesOfFinished(@Param("professionalId") UUID professionalId,
                                              @Param("dateFrom") OffsetDateTime dateFrom, @Param("dateTo") OffsetDateTime dateTo);
}
