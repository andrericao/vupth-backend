package com.ospaulos.vupth.domain.attendance.cut.service.impl;

import com.ospaulos.vupth.domain.attendance.exception.CutRequestDayException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.WeekdayHours;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEC-460 (dia liberado nao recebe solicitacao) e DEC-461 (folga, opcao A) no pedido com horario. */
class CutRequestDayRuleTest {

    private static final LocalDate TODAY = BusinessClock.today();
    private static final LocalDate FAR = TODAY.plusDays(3);

    private static Professional professional(OpenStatus store, BusinessHours storeHours) {
        Professional p = new Professional(new BaseUser("p@vupth.test"));
        Establishment e = new Establishment();
        e.setOpenStatus(store);
        if (storeHours != null) {
            e.applyBusinessHours(storeHours);
        }
        p.setEstablishment(e);
        return p;
    }

    private static BusinessHours week(DayOfWeek closed) {
        List<WeekdayHours> days = Arrays.stream(DayOfWeek.values())
                .map(d -> new WeekdayHours(d, d == closed ? DayHours.closedDay() : DayHours.open(LocalTime.of(8, 0), LocalTime.of(20, 0))))
                .toList();
        return BusinessHours.of(days, Map.of());
    }

    private static OffsetDateTime at(LocalDate day) {
        return BusinessClock.at(day, LocalTime.of(10, 0));
    }

    private static String code(Professional p, LocalDate day) {
        try {
            CutRequestServiceImpl.rejectIfDayNotRequestable(p, at(day));
            return null;
        } catch (CutRequestDayException e) {
            return e.getCode();
        }
    }

    @Test
    @DisplayName("sem horario ('assim que abrir'): sempre passa")
    void withoutTime() {
        Professional p = professional(OpenStatus.OPEN, null);
        p.applyWorkingHours(week(null));
        assertThatCode(() -> CutRequestServiceImpl.rejectIfDayNotRequestable(p, null)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("semana montada: dia aberto nela e liberado -> 422 CUT_REQUEST_DAY_RELEASED (DEC-460)")
    void releasedDay() {
        Professional p = professional(OpenStatus.CLOSED, null);
        p.applyWorkingHours(week(null));
        assertThat(code(p, FAR)).isEqualTo("CUT_REQUEST_DAY_RELEASED");
        assertThatThrownBy(() -> CutRequestServiceImpl.rejectIfDayNotRequestable(p, at(FAR)))
                .hasMessageContaining("agende direto");
    }

    @Test
    @DisplayName("sem semana (DEC-484): a data aberta a mao e liberada, no horario dela; as outras seguem solicitacao")
    void dayOpenedByHandIsReleased() {
        Professional p = professional(OpenStatus.CLOSED, week(null));
        p.applyWorkingHours(BusinessHours.notConfigured().withOpenDay(FAR, DayHours.open(LocalTime.of(9, 0), LocalTime.of(12, 0)), TODAY));
        assertThat(code(p, FAR)).isEqualTo("CUT_REQUEST_DAY_RELEASED");
        assertThat(CutRequestServiceImpl.isAgendaClosedOn(p, at(FAR))).isFalse();
        assertThat(p.getEffectiveHours().isWithin(FAR, LocalTime.of(10, 0))).isTrue();
        assertThat(p.getEffectiveHours().isWithin(FAR, LocalTime.of(15, 0))).isFalse();
        assertThat(code(p, FAR.plusDays(1))).isNull();
        assertThat(CutRequestServiceImpl.isAgendaClosedOn(p, at(FAR.plusDays(1)))).isTrue();
        assertThat(p.getEffectiveHours().isWithin(FAR.plusDays(1), LocalTime.of(15, 0))).isTrue();
    }

    @Test
    @DisplayName("so agenda (DEC-484): pedido de hoje com horario vira agendamento; com fila, entra na fila")
    void agendaOnlyTurnsTodayIntoAppointment() {
        Professional p = professional(OpenStatus.CLOSED, null);
        OffsetDateTime now = at(TODAY);
        assertThat(CutRequestServiceImpl.becomesAppointment(p, now.plusHours(1), now, p.zone())).isFalse();
        p.setOperationMode(com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY);
        assertThat(CutRequestServiceImpl.becomesAppointment(p, now.plusHours(1), now, p.zone())).isTrue();
        assertThat(CutRequestServiceImpl.becomesAppointment(p, null, now, p.zone())).isFalse();
    }

    @Test
    @DisplayName("semana montada: dia fechado nela e folga -> 422 CUT_REQUEST_DAY_OFF (DEC-461)")
    void dayOff() {
        Professional p = professional(OpenStatus.CLOSED, null);
        p.applyWorkingHours(week(FAR.getDayOfWeek()));
        assertThat(code(p, FAR)).isEqualTo("CUT_REQUEST_DAY_OFF");
        assertThat(p.isDayOffOn(FAR)).isTrue();
    }

    @Test
    @DisplayName("folga hoje com a loja aberta: nao e folga nem liberado -> solicita (DEC-456)")
    void dayOffTodayStoreOpen() {
        Professional p = professional(OpenStatus.OPEN, null);
        p.applyWorkingHours(week(TODAY.getDayOfWeek()));
        assertThat(code(p, TODAY)).isNull();
        assertThat(p.isDayOffOn(TODAY)).isFalse();
    }

    @Test
    @DisplayName("DEC-577: folga hoje, mas ELE esta em expediente com a loja aberta -> liberado, no horario da loja; outro dia fechado segue folga")
    void openedOnClosedDay() {
        Professional p = professional(OpenStatus.OPEN, week(null));
        p.applyWorkingHours(week(TODAY.getDayOfWeek()));
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertThat(p.isAgendaReleasedOn(TODAY)).isTrue();
        assertThat(p.isDayOffOn(TODAY)).isFalse();
        assertThat(p.getEffectiveHours().on(TODAY).opens()).isEqualTo(LocalTime.of(8, 0));
        assertThat(p.getEffectiveHours().on(TODAY).closes()).isEqualTo(LocalTime.of(20, 0));
        assertThat(code(p, TODAY)).isEqualTo("CUT_REQUEST_DAY_RELEASED");
        assertThat(p.isAgendaReleasedOn(TODAY.plusDays(7))).isFalse();
        assertThat(code(p, TODAY.plusDays(7))).isEqualTo("CUT_REQUEST_DAY_OFF");
        assertThat(p.getWorkingHours().on(TODAY).closed()).as("a semana dele nao muda").isTrue();
    }

    @Test
    @DisplayName("DEC-577: loja sem horario -> o dia todo; loja que tambem fecha hoje -> sem horario para marcar, segue nao liberado")
    void openedOnClosedDayStoreHours() {
        Professional p = professional(OpenStatus.OPEN, null);
        p.applyWorkingHours(week(TODAY.getDayOfWeek()));
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertThat(p.isAgendaReleasedOn(TODAY)).isTrue();
        assertThat(p.getEffectiveHours().on(TODAY).closes()).isEqualTo(LocalTime.of(23, 59));

        Professional both = professional(OpenStatus.OPEN, week(TODAY.getDayOfWeek()));
        both.applyWorkingHours(week(TODAY.getDayOfWeek()));
        both.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertThat(both.isAgendaReleasedOn(TODAY)).isFalse();
        assertThat(both.getEffectiveHours().on(TODAY).closed()).isTrue();
    }

    @Test
    @DisplayName("sem semana: dia futuro nao liberado -> solicita; hoje com a loja aberta e liberado -> 422 DAY_RELEASED")
    void withoutWeek() {
        Professional open = professional(OpenStatus.OPEN, null);
        assertThat(code(open, FAR)).isNull();
        assertThat(code(open, TODAY)).isEqualTo("CUT_REQUEST_DAY_RELEASED");
        assertThat(open.isDayOffOn(FAR)).isFalse();

        Professional closed = professional(OpenStatus.CLOSED, null);
        assertThat(code(closed, TODAY)).isNull();
    }

    @Test
    @DisplayName("dia aberto na semana dele, mas a loja nao abre nesse dia: nao e liberado de fato -> nao recusa como liberado")
    void storeClosedThatDay() {
        Professional p = professional(OpenStatus.CLOSED, week(FAR.getDayOfWeek()));
        p.applyWorkingHours(week(null));
        assertThat(code(p, FAR)).isNull();
    }
}
