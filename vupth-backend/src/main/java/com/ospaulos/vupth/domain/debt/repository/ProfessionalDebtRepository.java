package com.ospaulos.vupth.domain.debt.repository;

import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface ProfessionalDebtRepository extends JpaRepository<ProfessionalDebt, UUID> {

    boolean existsByAttendanceIdAndOrigin(UUID attendanceId, com.ospaulos.vupth.domain.debt.model.DebtOrigin origin);

    List<ProfessionalDebt> findByAttendanceIdAndOriginAndStatusIn(UUID attendanceId,
            com.ospaulos.vupth.domain.debt.model.DebtOrigin origin, java.util.Collection<DebtStatus> statuses);

    /**
     * historico-de-dividas (DEC-348): o que nasceu ou foi quitado no periodo, do profissional; sem o abatimento ainda nao pago
     * (PENDING) nem o cancelado, que nao aconteceram.
     */
    @Query("""
        SELECT d FROM ProfessionalDebt d
        WHERE d.professionalId = :professionalId
          AND d.status NOT IN (com.ospaulos.vupth.domain.debt.model.DebtStatus.PENDING, com.ospaulos.vupth.domain.debt.model.DebtStatus.CANCELED)
          AND ((d.createdAt >= :from AND d.createdAt < :to) OR (d.settledAt >= :from AND d.settledAt < :to))
        ORDER BY d.createdAt DESC
        """)
    List<ProfessionalDebt> history(@Param("professionalId") UUID professionalId, @Param("from") java.time.OffsetDateTime from,
                                   @Param("to") java.time.OffsetDateTime to);

    /**
     * abatimento-da-divida (DEC-343): o que ainda da para abater da divida real — a aberta menos o abatimento ja reservado em
     * cobrancas do Asaas que ainda nao foram pagas (PENDING, negativo).
     */
    @Query("""
        SELECT COALESCE(SUM(d.amount), 0) FROM ProfessionalDebt d
        WHERE d.professionalId = :professionalId AND d.simulated = false
          AND d.status IN (com.ospaulos.vupth.domain.debt.model.DebtStatus.OPEN, com.ospaulos.vupth.domain.debt.model.DebtStatus.PENDING)
        """)
    BigDecimal sumAbatable(@Param("professionalId") UUID professionalId);

    List<ProfessionalDebt> findByAttendanceIdIn(java.util.Collection<UUID> attendanceIds);

    List<ProfessionalDebt> findByProfessionalIdOrderByCreatedAtDesc(UUID professionalId);

    List<ProfessionalDebt> findByProfessionalIdAndStatusAndSimulated(UUID professionalId, DebtStatus status, boolean simulated);

    /** O que cada profissional deve (ou, com {@code simulated}, o que deveria no teste), so as abertas. */
    @Query("""
        SELECT d.professionalId, SUM(d.amount) FROM ProfessionalDebt d
        WHERE d.status = com.ospaulos.vupth.domain.debt.model.DebtStatus.OPEN AND d.simulated = :simulated
        GROUP BY d.professionalId ORDER BY SUM(d.amount) DESC
        """)
    List<Object[]> openByProfessional(@Param("simulated") boolean simulated);

    @Query("""
        SELECT COALESCE(SUM(d.amount), 0) FROM ProfessionalDebt d
        WHERE d.professionalId = :professionalId AND d.status = com.ospaulos.vupth.domain.debt.model.DebtStatus.OPEN
          AND d.simulated = :simulated
        """)
    BigDecimal sumOpen(@Param("professionalId") UUID professionalId, @Param("simulated") boolean simulated);
}
