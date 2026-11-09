package com.ospaulos.vupth.domain.queue.vacancy.repository;

import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyWatch;
import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyWatchStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface VacancyWatchRepository extends JpaRepository<VacancyWatch, UUID> {

    List<VacancyWatch> findByEstablishmentIdAndStatus(UUID establishmentId, VacancyWatchStatus status);

    List<VacancyWatch> findByClientIdAndStatusOrderByCreatedAtDesc(UUID clientId, VacancyWatchStatus status);
}
