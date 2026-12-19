package com.ospaulos.vupth.unit.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import com.ospaulos.vupth.domain.client.repository.ClientPenaltyEventRepository;
import com.ospaulos.vupth.domain.debt.model.DebtOrigin;
import com.ospaulos.vupth.domain.debt.model.DebtStatus;
import com.ospaulos.vupth.domain.debt.model.ProfessionalDebt;
import com.ospaulos.vupth.domain.debt.repository.ProfessionalDebtRepository;
import com.ospaulos.vupth.domain.debt.service.DebtDetailService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** divida-detalhada-para-o-painel (DEC-420/427): multa + valor do app - abatimentos = total, sempre. */
class DebtDetailServiceTest {

    private final ProfessionalDebtRepository debts = mock(ProfessionalDebtRepository.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final ClientPenaltyEventRepository penalties = mock(ClientPenaltyEventRepository.class);
    private final DebtDetailService service = new DebtDetailService(debts, attendances, penalties);

    private final UUID pro = UUID.randomUUID();
    private final List<ProfessionalDebt> rows = new ArrayList<>();
    private final List<Attendance> visits = new ArrayList<>();
    private final List<ClientPenaltyEvent> fines = new ArrayList<>();

    /** Servico de R$ 32,90 (o profissional recebe 30,00). */
    private Attendance visit(String received, String fine) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setTotalValue(new BigDecimal("32.90"));
        ReflectionTestUtils.setField(a, "proReceives", new BigDecimal("30.00"));
        if (received != null) {
            a.setReceivedAmount(new BigDecimal(received));
        }
        visits.add(a);
        if (fine != null) {
            ClientPenaltyEvent event = new ClientPenaltyEvent();
            event.setAmount(new BigDecimal(fine));
            event.setChargedAttendanceId(a.getId());
            fines.add(event);
        }
        return a;
    }

    private void row(UUID attendance, String amount, DebtOrigin origin) {
        rows.add(new ProfessionalDebt(pro, attendance, new BigDecimal(amount), origin, false, OffsetDateTime.now()));
    }

    private DebtDetailService.Part real() {
        when(debts.findByProfessionalIdAndStatusAndSimulated(pro, DebtStatus.OPEN, false)).thenReturn(rows);
        when(debts.findByProfessionalIdAndStatusAndSimulated(pro, DebtStatus.OPEN, true)).thenReturn(List.of());
        when(attendances.findAllById(any())).thenReturn(visits);
        when(penalties.findByChargedAttendanceIdInOrderByCreatedAtAsc(any())).thenReturn(fines);
        DebtDetailService.Detail detail = service.detail(pro);
        assertThat(detail.simulated().total()).isEqualByComparingTo("0");
        assertThat(detail.simulated().items()).isEmpty();
        DebtDetailService.Part real = detail.real();
        assertThat(real.total()).as("a conta fecha com o saldo")
                .isEqualByComparingTo(rows.stream().map(ProfessionalDebt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        return real;
    }

    @Test
    @DisplayName("por fora com multa de 5: 5,00 de multa e 2,90 do app; o abatimento de 5,00 desconta: total 2,90")
    void separates() {
        row(visit("37.90", "5.00").getId(), "7.90", DebtOrigin.PAID_OUTSIDE);
        row(visit(null, null).getId(), "-5.00", DebtOrigin.ABATEMENT);

        DebtDetailService.Part real = real();

        assertThat(real.total()).isEqualByComparingTo("2.90");
        assertThat(real.penaltyAmount()).isEqualByComparingTo("5.00");
        assertThat(real.appAmount()).isEqualByComparingTo("2.90");
        assertThat(real.abatedAmount()).isEqualByComparingTo("5.00");
        assertThat(real.items()).hasSize(2).allMatch(l -> l.appointmentId() != null);
    }

    @Test
    @DisplayName("valor digitado sem a multa: a divida e so do app")
    void typedWithoutPenalty() {
        row(visit("32.90", "5.00").getId(), "2.90", DebtOrigin.PAID_OUTSIDE);
        DebtDetailService.Part real = real();
        assertThat(real.penaltyAmount()).isEqualByComparingTo("0");
        assertThat(real.appAmount()).isEqualByComparingTo("2.90");
    }

    @Test
    @DisplayName("divida so da metade do app no encaixe (chave de taxa desligada): nao vira multa")
    void fitInShareOnly() {
        row(visit("37.90", "5.00").getId(), "7.51", DebtOrigin.PAID_OUTSIDE);
        DebtDetailService.Part real = real();
        assertThat(real.penaltyAmount()).isEqualByComparingTo("0");
        assertThat(real.appAmount()).isEqualByComparingTo("7.51");
    }

    @Test
    @DisplayName("atendimento que nao existe mais: a linha fica, com o valor no app")
    void missingAttendance() {
        row(UUID.randomUUID(), "2.90", DebtOrigin.PAID_OUTSIDE);
        DebtDetailService.Part real = real();
        assertThat(real.appAmount()).isEqualByComparingTo("2.90");
        assertThat(real.items().get(0).serviceNames()).isEmpty();
    }

    @Test
    @DisplayName("sem divida: zeros e lista vazia")
    void nothing() {
        assertThat(real().items()).isEmpty();
    }
}
