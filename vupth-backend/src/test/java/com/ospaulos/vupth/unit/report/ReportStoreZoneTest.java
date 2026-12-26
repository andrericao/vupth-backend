package com.ospaulos.vupth.unit.report;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalShiftRepository;
import com.ospaulos.vupth.domain.report.service.impl.ReportServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** fuso-da-loja (DEC-519): o dono com lojas em fusos diferentes ve cada corte no dia da loja em que ele foi feito. */
@ExtendWith(MockitoExtension.class)
class ReportStoreZoneTest {

    @Mock AttendanceRepository attendanceRepository;
    @Mock ProfessionalRepository professionalRepository;
    @Mock EstablishmentRepository establishmentRepository;
    @Mock ProfessionalShiftRepository shiftRepository;
    @Mock com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository debtRepository;

    @InjectMocks ReportServiceImpl reportService;

    private static final LocalDate EVE = LocalDate.of(2026, 12, 24);

    private static Establishment store(String zone) {
        Establishment e = new Establishment();
        e.setId(UUID.randomUUID());
        e.setName(zone);
        e.setTimeZone(zone);
        return e;
    }

    private static Attendance cut(Establishment store, String at) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setEstablishment(store);
        a.setScheduledTime(OffsetDateTime.parse(at));
        a.setTotalValue(BigDecimal.TEN);
        return a;
    }

    @Test
    @DisplayName("dia 24: cada loja e buscada da meia-noite a meia-noite dela, e a serie separa o corte de Noronha no dia 25")
    void eachStoreInItsOwnDay() {
        UUID ownerId = UUID.randomUUID();
        Establishment sp = store("America/Sao_Paulo");
        Establishment manaus = store("America/Manaus");
        Establishment noronha = store("America/Noronha");
        when(establishmentRepository.findByOwnerId(ownerId)).thenReturn(List.of(sp, manaus, noronha));
        // o mesmo instante nas tres: 23:30 em Sao Paulo, 22:30 em Manaus, 00:30 do dia 25 em Noronha
        List<Attendance> all = List.of(cut(sp, "2026-12-25T02:30:00Z"), cut(manaus, "2026-12-25T02:30:00Z"),
                cut(noronha, "2026-12-25T02:30:00Z"));
        when(attendanceRepository.findFinishedByEstablishmentsBetween(any(), any(), any())).thenAnswer(call -> {
            Collection<UUID> ids = call.getArgument(0);
            Instant from = call.<OffsetDateTime>getArgument(1).toInstant();
            Instant to = call.<OffsetDateTime>getArgument(2).toInstant();
            return all.stream().filter(a -> ids.contains(a.getEstablishment().getId()))
                    .filter(a -> !a.getScheduledTime().toInstant().isBefore(from) && a.getScheduledTime().toInstant().isBefore(to))
                    .toList();
        });

        var onlyEve = reportService.getOwnerReport(ownerId, EVE, EVE, "day", null);
        assertThat(onlyEve.total().finished()).isEqualTo(2);
        assertThat(onlyEve.series()).extracting(p -> p.from()).containsExactly(EVE);

        var bothDays = reportService.getOwnerReport(ownerId, EVE, EVE.plusDays(1), "day", null);
        assertThat(bothDays.series()).extracting(p -> p.from()).containsExactly(EVE, EVE.plusDays(1));
        assertThat(bothDays.series()).extracting(p -> p.summary().finished()).containsExactly(2L, 1L);
        assertThat(bothDays.stores()).allSatisfy(s -> assertThat(s.summary().finished()).isEqualTo(1));
    }
}
