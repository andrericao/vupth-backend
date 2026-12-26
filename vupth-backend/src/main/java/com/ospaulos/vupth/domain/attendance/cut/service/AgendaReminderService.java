package com.ospaulos.vupth.domain.attendance.cut.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.model.CutRequest;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

/**
 * Aviso diario do profissional (DEC-302). O app pergunta na primeira abertura do dia:
 * <ul>
 *   <li>{@code pending_soon}: pedidos pendentes para dali a {@value #SOON_DAYS} dias ou menos, inclusive hoje (o dot leva a
 *   tela de solicitacoes);</li>
 *   <li>{@code next_week_reminder}: sem pedido pendente, a partir de {@value #DAYS_BEFORE_WEEK} dias antes da semana seguinte
 *   (segunda a domingo) e com ela toda sem agenda liberada, lembra de liberar. Some com o "nao ver mais".</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Transactional
public class AgendaReminderService {

    static final int SOON_DAYS = 3;
    static final int DAYS_BEFORE_WEEK = 3;

    private final CutRequestRepository cutRequestRepository;
    private final ProfessionalRepository professionalRepository;

    public record AgendaReminderResponse(
            @JsonProperty("pending_soon") int pendingSoon,
            @JsonProperty("next_week_reminder") boolean nextWeekReminder,
            @JsonProperty("next_week_start") LocalDate nextWeekStart,
            @JsonProperty("next_week_reminder_hidden") boolean nextWeekReminderHidden) {
    }

    @Transactional(readOnly = true)
    public AgendaReminderResponse get(UUID professionalId) {
        return get(professionalId, BusinessClock.today(load(professionalId).zone()));
    }

    AgendaReminderResponse get(UUID professionalId, LocalDate today) {
        Professional professional = load(professionalId);
        List<CutRequest> pending = cutRequestRepository
                .findByProfessionalIdAndStatusOrderByCreatedAtAsc(professionalId, CutRequestStatus.PENDING);
        LocalDate limit = today.plusDays(SOON_DAYS);
        int soon = (int) pending.stream()
                .map(c -> c.getDesiredTime() == null ? today : BusinessClock.dateAt(c.getDesiredTime(), professional.zone()))
                .filter(d -> !d.isAfter(limit))
                .count();
        LocalDate nextWeek = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        boolean inWindow = !today.isBefore(nextWeek.minusDays(DAYS_BEFORE_WEEK));
        boolean weekClosed = true;
        for (int i = 0; i < 7 && weekClosed; i++) {
            weekClosed = !professional.isAgendaReleasedOn(nextWeek.plusDays(i));
        }
        boolean remind = pending.isEmpty() && inWindow && weekClosed && !professional.isNextWeekReminderHidden();
        return new AgendaReminderResponse(soon, remind, nextWeek, professional.isNextWeekReminderHidden());
    }

    /** "Nao ver mais" ({@code hidden=true}) ou voltar a ver ({@code false}) o lembrete da semana seguinte. */
    public AgendaReminderResponse hideNextWeek(UUID professionalId, boolean hidden) {
        Professional professional = load(professionalId);
        professional.setNextWeekReminderHidden(hidden);
        professionalRepository.save(professional);
        return get(professionalId);
    }

    private Professional load(UUID professionalId) {
        return professionalRepository.findById(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));
    }
}
