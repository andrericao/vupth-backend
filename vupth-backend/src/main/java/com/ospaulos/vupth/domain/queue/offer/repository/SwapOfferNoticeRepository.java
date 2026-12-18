package com.ospaulos.vupth.domain.queue.offer.repository;

import com.ospaulos.vupth.domain.queue.offer.model.SwapOfferNotice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SwapOfferNoticeRepository extends JpaRepository<SwapOfferNotice, UUID> {

    Optional<SwapOfferNotice> findBySwapOfferIdAndClientId(UUID swapOfferId, UUID clientId);

    List<SwapOfferNotice> findBySwapOfferIdAndWave(UUID swapOfferId, Integer wave);

    /** Os pedidos que o cliente recusou (somem da lista dele). */
    List<SwapOfferNotice> findByClientIdAndRefusedAtIsNotNull(UUID clientId);
}
