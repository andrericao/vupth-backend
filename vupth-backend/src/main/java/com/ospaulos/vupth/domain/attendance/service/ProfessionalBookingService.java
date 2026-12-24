package com.ospaulos.vupth.domain.attendance.service;

import com.ospaulos.vupth.api.attendance.dto.request.ProfessionalBookingRequest;
import com.ospaulos.vupth.api.attendance.dto.response.BookableClientResponse;
import com.ospaulos.vupth.api.attendance.dto.response.IntentionResponse;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException;
import com.ospaulos.vupth.domain.attendance.exception.AgendaConflictException.Conflict;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.exception.BookingClientNameRequiredException;
import com.ospaulos.vupth.domain.attendance.exception.BookingClientNotKnownException;
import com.ospaulos.vupth.domain.attendance.exception.BookingNotCancellableException;
import com.ospaulos.vupth.domain.attendance.exception.IntentionHorizonExceededException;
import com.ospaulos.vupth.domain.attendance.exception.SelfBookingException;
import com.ospaulos.vupth.domain.attendance.exception.ServiceItemNotOfProfessionalException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.Client;
import com.ospaulos.vupth.domain.client.repository.ClientRepository;
import com.ospaulos.vupth.domain.client.service.ClientAbsenceService;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.payment.service.CpfLock;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.service.QueueUtils;
import com.ospaulos.vupth.domain.serviceItem.exception.ServiceItemNotFoundException;
import com.ospaulos.vupth.domain.serviceItem.model.ServiceItem;
import com.ospaulos.vupth.domain.serviceItem.repository.ServiceItemRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.testrun.service.TestRunService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * agenda-pelo-profissional (DEC-299, 04/12): o profissional agenda cliente em data futura, com ou sem app. O agendamento e uma
 * INTENTION com {@code bookedByProfessional}: entra na fila pelo mesmo gatilho das demais. Conflito nao recusa: avisa, e o
 * profissional decide.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfessionalBookingService {

    /** Prazo do profissional; o cliente continua em 30. */
    static final int HORIZON_DAYS = 90;
    private static final int SUGGESTION_SCAN = 500;

    private final AttendanceRepository attendanceRepository;
    private final ProfessionalRepository professionalRepository;
    private final ServiceItemRepository serviceItemRepository;
    private final ClientRepository clientRepository;
    private final TestRunService testRunService;
    private final ClientAbsenceService clientAbsenceService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    @Autowired(required = false)
    private CpfLock cpfLock;

    @Transactional
    public IntentionResponse create(UUID professionalId, ProfessionalBookingRequest request) {
        Professional professional = professionalRepository.findById(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));
        Establishment establishment = professional.getEstablishment();
        if (establishment == null) {
            throw new ProfessionalNotAffiliatedException(professionalId);
        }
        assertAcceptsClients(establishment, professional);

        OffsetDateTime now = OffsetDateTime.now();
        OffsetDateTime desired = request.desiredTime();
        if (!desired.isAfter(now)) {
            throw new IllegalArgumentException("desiredTime deve estar no futuro: " + desired);
        }
        if (desired.isAfter(now.plusDays(HORIZON_DAYS))) {
            throw new IntentionHorizonExceededException(desired, HORIZON_DAYS);
        }

        Client client = null;
        String guestName = null;
        String guestPhone = null;
        if (request.clientId() != null) {
            SelfBookingException.rejectIfSame(request.clientId(), professionalId);
            if (!attendanceRepository.existsByClient_IdAndProfessional_Id(request.clientId(), professionalId)) {
                throw new BookingClientNotKnownException();
            }
            client = clientRepository.findById(request.clientId()).orElseThrow(BookingClientNotKnownException::new);
        } else {
            guestName = request.clientName() == null ? "" : request.clientName().strip();
            if (guestName.isEmpty()) {
                throw new BookingClientNameRequiredException();
            }
            if (request.clientPhone() != null && !request.clientPhone().isBlank()) {
                guestPhone = request.clientPhone().strip();
            }
        }

        List<ServiceItem> serviceItems = serviceItemRepository.findAllById(request.serviceItemIds());
        if (serviceItems.isEmpty()) {
            throw new ServiceItemNotFoundException();
        }
        for (ServiceItem item : serviceItems) {
            if (item.getProfessional() == null || !professionalId.equals(item.getProfessional().getId())) {
                throw new ServiceItemNotOfProfessionalException(item.getId(), professionalId);
            }
        }
        ServiceItemNotFoundException.rejectRemoved(serviceItems);
        int duration = serviceItems.stream()
                .mapToInt(i -> i.getEstimatedMinutes() != null ? i.getEstimatedMinutes() : 0).sum();

        professionalRepository.lockById(professionalId); // a checagem do conflito e a gravacao viram uma coisa so
        if (!request.confirmConflict()) {
            List<Conflict> conflicts = conflicts(professional, establishment, desired, duration);
            if (!conflicts.isEmpty()) {
                throw new AgendaConflictException(conflicts);
            }
        }

        Attendance attendance = new Attendance();
        attendance.setProfessional(professional);
        attendance.setEstablishment(establishment);
        attendance.setClient(client);
        attendance.setGuestName(guestName);
        attendance.setGuestPhone(guestPhone);
        attendance.setServiceItems(serviceItems);
        attendance.setStatus(AttendanceStatus.INTENTION);
        attendance.setBookedByProfessional(true);
        attendance.setDesiredTime(desired);
        attendance.setWaitToleranceMinutes(request.toleranceMinutes()); // DEC-313: nula = o padrao
        attendance.setScheduledTime(desired); // horario garantido: nao e empurrado
        testRunService.tag(attendance);
        attendance.setPrepayRequired(client != null && !attendance.isTest()
                && clientAbsenceService.prepayRequired(client.getId()));
        Attendance saved = attendanceRepository.save(attendance);
        // DEC-515: as solicitacoes de outras pessoas para este horario se ajustam (ate 10 min) ou se encerram com aviso
        eventPublisher.publishEvent(new com.ospaulos.vupth.domain.attendance.event.AgendaSlotTakenEvent(
                professionalId, client != null ? client.getId() : null, desired, duration));
        log.info("[Booking] profissional={} agendou id={} para {}", professionalId, saved.getId(), desired);
        return IntentionResponse.fromEntity(saved, desired);
    }

    /** O profissional desfaz um horario que ele marcou e que ainda nao entrou na fila. Sem multa. */
    @Transactional
    public void cancel(UUID professionalId, UUID attendanceId) {
        Attendance attendance = attendanceRepository.findByIdEager(attendanceId)
                .filter(a -> a.getProfessional().getId().equals(professionalId))
                .orElseThrow(() -> new AttendanceNotFoundException(attendanceId));
        if (!attendance.isBookedByProfessional() || attendance.getStatus() != AttendanceStatus.INTENTION) {
            throw new BookingNotCancellableException();
        }
        attendance.setStatus(AttendanceStatus.CANCELLED);
        attendanceRepository.save(attendance);
        log.info("[Booking] profissional={} cancelou id={}", professionalId, attendanceId);
    }

    /** Nomes para sugerir: quem este profissional ja atendeu ou agendou, o mais recente primeiro. */
    @Transactional(readOnly = true)
    public List<BookableClientResponse> knownClients(UUID professionalId) {
        Map<String, BookableClientResponse> known = new LinkedHashMap<>();
        for (Attendance a : attendanceRepository.findRecentByProfessional(professionalId, PageRequest.of(0, SUGGESTION_SCAN))) {
            Client client = a.getClient();
            if (client != null) {
                if (!client.getId().equals(professionalId)) {
                    known.putIfAbsent(client.getId().toString(),
                            new BookableClientResponse(client.getId(), client.getFirstName(), null));
                }
                continue;
            }
            String name = a.getGuestName() == null ? "" : a.getGuestName().strip();
            // nome anonimizado (12 hex) nao e sugestao
            if (name.isEmpty() || name.matches("[0-9a-f]{12}")) {
                continue;
            }
            known.putIfAbsent("guest:" + name.toLowerCase(Locale.ROOT),
                    new BookableClientResponse(null, name, a.getGuestPhone()));
        }
        return new ArrayList<>(known.values());
    }

    private List<Conflict> conflicts(Professional professional, Establishment establishment,
                                     OffsetDateTime start, int duration) {
        List<Conflict> found = new ArrayList<>();
        OffsetDateTime end = start.plusMinutes(duration);
        for (Attendance other : attendanceRepository.findIntentionsByProfessional(professional.getId())) {
            OffsetDateTime otherStart = other.getScheduledTime();
            int otherDuration = other.getEstimatedTotalMinutes();
            if (otherStart.isBefore(end) && start.isBefore(otherStart.plusMinutes(otherDuration))) {
                found.add(new Conflict(AgendaConflictException.Type.APPOINTMENT, otherStart, otherDuration,
                        other.getClient() != null ? other.getClient().getFirstName() : other.getGuestName()));
            }
        }
        if (!QueueUtils.pushPastBreaks(start, duration, professional.getIntervals()).equals(start)) {
            found.add(new Conflict(AgendaConflictException.Type.BREAK, null, null, null));
        }
        BusinessHours hours = BusinessHours.effective(establishment.getBusinessHours(), professional.getWorkingHours());
        if (!establishment.isWithinBusinessHours(start)
                || !hours.isWithin(BusinessClock.dateAt(start, establishment.zone()), BusinessClock.timeAt(start, establishment.zone()))) {
            found.add(new Conflict(AgendaConflictException.Type.OUTSIDE_HOURS, null, null, null));
        }
        return found;
    }

    private void assertAcceptsClients(Establishment establishment, Professional professional) {
        if (!establishment.acceptsClients()) {
            throw new EstablishmentUnavailableException(establishment.getId());
        }
        if (cpfLock != null) {
            cpfLock.assertStoreAcceptsClients(establishment);
            cpfLock.assertProfessionalAcceptsClients(professional);
        }
    }
}
