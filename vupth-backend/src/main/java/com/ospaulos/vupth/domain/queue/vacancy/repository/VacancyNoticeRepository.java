package com.ospaulos.vupth.domain.queue.vacancy.repository;

import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyNotice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface VacancyNoticeRepository extends JpaRepository<VacancyNotice, UUID> {

    List<VacancyNotice> findByVacancyId(UUID vacancyId);

    List<VacancyNotice> findByClientId(UUID clientId);

    boolean existsByVacancyIdAndClientId(UUID vacancyId, UUID clientId);
}
