package com.ospaulos.vupth.domain.pricepolicy.repository;

import com.ospaulos.vupth.domain.pricepolicy.model.PriceChangeNotice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface PriceChangeNoticeRepository extends JpaRepository<PriceChangeNotice, UUID> {

    @Query("SELECT n FROM PriceChangeNotice n WHERE n.professionalId = :id AND n.appliedAt IS NULL AND n.canceledAt IS NULL "
            + "ORDER BY n.appliesAt, n.id")
    List<PriceChangeNotice> findOpen(@Param("id") UUID professionalId);

    @Query("SELECT n FROM PriceChangeNotice n WHERE n.appliedAt IS NULL AND n.canceledAt IS NULL AND n.appliesAt <= :now "
            + "ORDER BY n.appliesAt, n.id")
    List<PriceChangeNotice> findDue(@Param("now") OffsetDateTime now);
}
