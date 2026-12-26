package com.ospaulos.vupth.api.establishment.usecase;

import com.ospaulos.vupth.api.establishment.dto.request.EstablishmentQuickCreateRequest;
import com.ospaulos.vupth.api.establishment.dto.response.EstablishmentQuickCreateResponse;
import com.ospaulos.vupth.api.user.exception.UserNotFoundException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.EstablishmentStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.owner.repository.OwnerRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;

/**
 * Cadastro simplificado de establishment (MVP):
 *
 * Fluxo:
 *  1. The user is already authenticated (JWT) — userId is extracted from the token.
 *  2. If the user has no OWNER profile yet, one is created automatically.
 *  3. Criamos o Establishment com apenas o nome.
 *  4. The generated ID is a fixed UUID v4 — all attendances and service items
 *     futuros referenciam este ID.
 *  5. Optional fields (photo, services, address, hours) can be filled in later.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuickCreateEstablishmentUseCase {

    private final UserRepository userRepository;
    private final OwnerRepository ownerRepository;
    private final EstablishmentRepository establishmentRepository;
    private final com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository professionalRepository;

    /** loja-nasce-fechada-e-reset. Opcional nos testes de unidade. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.establishment.service.EstablishmentOpenStatusService openStatusService;

    /** O teto de lojas por dono (multi-loja-do-dono, 17/10: 5); {@code vupth.owner.max-stores}. */
    @org.springframework.beans.factory.annotation.Value("${vupth.owner.max-stores:5}")
    private int maxStores = 5;

    @Transactional
    public EstablishmentQuickCreateResponse execute(UUID userId, EstablishmentQuickCreateRequest request) {

        log.info("QuickCreateEstablishmentUseCase.execute() — user={} name={}", userId, request.name());

        // 1. Load authenticated user
        BaseUser user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException(userId));

        // 1b. DEC-513: quem atende na loja de outra pessoa sai dela primeiro; a segunda loja dele (filial) passa
        professionalRepository.findStoreOfSomeoneElse(userId).ifPresent(store -> {
            throw new com.ospaulos.vupth.domain.establishment.exception.LeaveEstablishmentFirstException(store);
        });

        // 2. Ensure OWNER profile exists (lazy creation — no forced pre-registration)
        if (!user.hasRole(RoleType.OWNER)) {
            user.addOwnerProfile();
            userRepository.save(user);
            log.info("Perfil OWNER created automaticamente para user={}", userId);
        }

        Owner owner = ownerRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("Owner profile not found after creation"));

        // 2b. O teto de lojas por dono: as inativas e as removidas nao contam
        if (establishmentRepository.countByOwner_IdAndStatusNotIn(userId,
                java.util.List.of(EstablishmentStatus.INACTIVE, EstablishmentStatus.REMOVED)) >= maxStores) {
            throw new com.ospaulos.vupth.domain.establishment.exception.OwnerStoreLimitException(maxStores);
        }

        // 3. Create establishment with minimum required data
        Establishment establishment = new Establishment();
        establishment.setName(request.name());
        establishment.setServiceType(request.serviceType());
        establishment.setServices(Set.of(request.serviceType()));
        establishment.setStatus(EstablishmentStatus.ACTIVE);
        establishment.setOpenStatus(OpenStatus.CLOSED);
        establishment.setOwner(owner);

        Establishment saved = establishmentRepository.save(establishment);
        if (openStatusService != null) {
            openStatusService.resetOperational(saved, OpenStatus.CLOSED);
        }

        log.info("Establishment created — id={} name={} owner={}", saved.getId(), saved.getName(), userId);

        return new EstablishmentQuickCreateResponse(
                saved.getId(),
                saved.getName(),
                request.serviceType(),
                EstablishmentStatus.ACTIVE.name(),
                OpenStatus.CLOSED.name(),
                owner.getId(),
                com.ospaulos.vupth.domain.shared.Utc.of(saved.getCreatedAt()), // DEC-274
                "Establishment created! Your ID is permanent. Fill in the rest whenever you want.",
                saved.getTimeZone()
        );
    }
}
