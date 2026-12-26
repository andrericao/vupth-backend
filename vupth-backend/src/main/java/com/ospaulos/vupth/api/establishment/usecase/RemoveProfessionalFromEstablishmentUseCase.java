package com.ospaulos.vupth.api.establishment.usecase;

import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.service.EstablishmentOpenStatusService;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHasActiveAttendancesException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RemoveProfessionalFromEstablishmentUseCase {

    private final EstablishmentRepository establishmentRepository;
    private final ProfessionalRepository professionalRepository;
    private final AttendanceRepository attendanceRepository;
    private final EstablishmentOpenStatusService openStatusService;
    private final com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher pushPublisher;

    @Transactional
    public void execute(UUID ownerId, UUID establishmentId, UUID professionalId) {
        log.info("[RemoveProfessional] execute — owner={} establishment={} professional={}",
                ownerId, establishmentId, professionalId);

        Establishment establishment = establishmentRepository.findByIdEager(establishmentId)
                .orElseThrow(() -> new EstablishmentNotFoundException(establishmentId));

        if (establishment.getOwner() == null ||
                !establishment.getOwner().getId().equals(ownerId)) {
            throw new EstablishmentAccessDeniedException(
                    "You can only remove professionals from your own establishments.");
        }

        Professional professional = professionalRepository.findById(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));

        if (professional.getEstablishment() == null ||
                !professional.getEstablishment().getId().equals(establishmentId)) {
            throw new ProfessionalNotFoundException(professionalId);
        }

        boolean hasActive = attendanceRepository.existsByProfessional_IdAndStatusIn(
                professionalId,
                List.of(AttendanceStatus.SCHEDULED, AttendanceStatus.IN_PROGRESS, AttendanceStatus.PAUSED, AttendanceStatus.PROCESSING));

        if (hasActive) {
            throw new ProfessionalHasActiveAttendancesException(professionalId);
        }

        professional.setEstablishment(null);
        professionalRepository.save(professional);

        // S1 fatia 2 — se saiu o ultimo WORKING/ON_BREAK, a loja fecha (recalculo atomico).
        // Saida OFF nao muda a presenca -> nao recalcula (preserva override manual do hibrido).
        if (professional.getWorkStatus() != null && professional.getWorkStatus().countsAsOpen()) {
            openStatusService.deriveFromProfessionals(establishmentId);
        }

        // DEC-173: ele volta a ficar sem loja e recebe um push
        if (!ownerId.equals(professionalId)) {
            pushPublisher.notifyUser(professionalId, "Você saiu da loja",
                    "O dono removeu você da loja " + establishment.getName() + ". Você pode pedir vínculo em outra.",
                    java.util.Map.of("type", "PROFESSIONAL_REMOVED_FROM_STORE", "establishmentId", String.valueOf(establishmentId)));
        }

        log.info("[RemoveProfessional] professional={} removed from establishment={}",
                professionalId, establishmentId);
    }
}
