package com.ospaulos.vupth.domain.attendance.cut.service;

import com.ospaulos.vupth.domain.attendance.cut.CutRequestStatus;
import com.ospaulos.vupth.domain.attendance.cut.model.CutRequest;
import com.ospaulos.vupth.domain.attendance.cut.repository.CutRequestRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** O aviso diario (DEC-302): pedidos ate 3 dias e o lembrete da semana seguinte (segunda a domingo). */
class AgendaReminderServiceTest {

    private final UUID profId = UUID.randomUUID();
    private final LocalDate friday = LocalDate.of(2026, 12, 11);
    private CutRequestRepository repo;
    private Professional professional;
    private AgendaReminderService service;
    private final List<CutRequest> pending = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repo = mock(CutRequestRepository.class);
        ProfessionalRepository profs = mock(ProfessionalRepository.class);
        professional = mock(Professional.class);
        when(profs.findById(profId)).thenReturn(Optional.of(professional));
        when(repo.findByProfessionalIdAndStatusOrderByCreatedAtAsc(profId, CutRequestStatus.PENDING)).thenReturn(pending);
        when(professional.isAgendaReleasedOn(any())).thenReturn(false);
        service = new AgendaReminderService(repo, profs);
    }

    private void pendingOn(LocalDate day) {
        CutRequest c = new CutRequest();
        c.setDesiredTime(day == null ? null : BusinessClock.at(day, LocalTime.NOON));
        pending.add(c);
    }

    @Test
    @DisplayName("sexta, sem pedido e com a semana seguinte toda fechada: lembra; a semana comeca na segunda")
    void remindsThreeDaysBefore() {
        var r = service.get(profId, friday);
        assertThat(r.nextWeekReminder()).isTrue();
        assertThat(r.nextWeekStart()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(r.pendingSoon()).isZero();
    }

    @Test
    @DisplayName("quinta ainda e cedo; um dia liberado na semana seguinte ou o nao ver mais tambem calam o lembrete")
    void quietCases() {
        assertThat(service.get(profId, friday.minusDays(1)).nextWeekReminder()).isFalse();
        when(professional.isAgendaReleasedOn(LocalDate.of(2026, 12, 16))).thenReturn(true);
        assertThat(service.get(profId, friday).nextWeekReminder()).isFalse();
        when(professional.isAgendaReleasedOn(any())).thenReturn(false);
        when(professional.isNextWeekReminderHidden()).thenReturn(true);
        assertThat(service.get(profId, friday).nextWeekReminder()).isFalse();
    }

    @Test
    @DisplayName("pedidos: hoje, o assim que abrir e ate 3 dias contam; o de 4 dias nao; com pedido, sem lembrete da semana")
    void pendingSoon() {
        pendingOn(friday);
        pendingOn(null);
        pendingOn(friday.plusDays(3));
        pendingOn(friday.plusDays(4));
        var r = service.get(profId, friday);
        assertThat(r.pendingSoon()).isEqualTo(3);
        assertThat(r.nextWeekReminder()).isFalse();
    }
}
