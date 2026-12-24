package com.ospaulos.vupth.domain.attendance.fitin.repository;

import com.ospaulos.vupth.domain.attendance.fitin.model.FitInRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface FitInRequestRepository extends JpaRepository<FitInRequest, UUID> {

    List<FitInRequest> findByProfessionalIdOrderByCreatedAtDesc(UUID professionalId);

    List<FitInRequest> findByClientIdOrderByCreatedAtDesc(UUID clientId);

    /** Trava o pedido ate o fim da transacao: aceitar, recusar, cancelar e contrapropor ao mesmo tempo viram um de cada vez. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT status FROM fit_in_request WHERE id = :id FOR UPDATE", nativeQuery = true)
    java.util.Optional<String> lockStatus(@org.springframework.data.repository.query.Param("id") UUID id);

    boolean existsByClientIdAndProfessionalIdAndStatusIn(UUID clientId, UUID professionalId,
                                                         java.util.Collection<com.ospaulos.vupth.domain.attendance.fitin.model.FitInStatus> statuses);
}
