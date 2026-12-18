package com.ospaulos.vupth.domain.investigation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvestigationResolutionRepository extends JpaRepository<InvestigationResolution, UUID> {

    List<InvestigationResolution> findByPaymentIdIn(Collection<String> paymentIds);

    Optional<InvestigationResolution> findByTypeAndPaymentId(String type, String paymentId);
}
