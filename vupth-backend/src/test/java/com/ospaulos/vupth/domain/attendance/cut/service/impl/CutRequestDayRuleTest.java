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
