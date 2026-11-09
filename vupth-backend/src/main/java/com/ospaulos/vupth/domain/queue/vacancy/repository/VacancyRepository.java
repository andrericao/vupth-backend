package com.ospaulos.vupth.domain.queue.vacancy.repository;

import com.ospaulos.vupth.domain.queue.vacancy.model.Vacancy;
import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface VacancyRepository extends JpaRepository<Vacancy, UUID> {

    List<Vacancy> findByProfessionalIdAndStatus(UUID professionalId, VacancyStatus status);

    List<Vacancy> findBySourceAttendanceIdAndStatus(UUID sourceAttendanceId, VacancyStatus status);

    /** Houve aceite vindo da fila ha pouco: o buraco que ele abriu so fecha, sem oferta em cadeia (DEC-191). */
    boolean existsByProfessionalIdAndFilledFromQueueTrueAndFilledAtAfter(UUID professionalId, OffsetDateTime after);

    /**
     * DEC-191: o aceite atomico. So uma linha passa de OPEN para FILLED; quem chega depois recebe 0 e a vaga ja esta preenchida.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Vacancy v SET v.status = com.ospaulos.vupth.domain.queue.vacancy.model.VacancyStatus.FILLED,
                   v.filledByClientId = :clientId, v.filledAt = :now, v.filledFromQueue = :fromQueue
             WHERE v.id = :id AND v.status = com.ospaulos.vupth.domain.queue.vacancy.model.VacancyStatus.OPEN
            """)
    int fill(@Param("id") UUID id, @Param("clientId") UUID clientId, @Param("now") OffsetDateTime now,
             @Param("fromQueue") boolean fromQueue);
}
