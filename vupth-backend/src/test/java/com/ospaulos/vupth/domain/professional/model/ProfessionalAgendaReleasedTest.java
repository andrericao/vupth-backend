package com.ospaulos.vupth.domain.professional.model;

import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.WeekdayHours;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DEC-456 (altera a DEC-302): a loja aberta hoje libera a agenda de hoje de quem nao montou a semana. */
class ProfessionalAgendaReleasedTest {

    private static final LocalDate TODAY = BusinessClock.today();

    private static Professional professional(OpenStatus store) {
        Professional p = new Professional(new BaseUser("p@vupth.test"));
        if (store != null) {
            Establishment e = new Establishment();
            e.setOpenStatus(store);
            p.setEstablishment(e);
        }
        return p;
    }

    /** Semana montada com hoje aberto ou fechado (os outros dias abertos). */
    private static void week(Professional p, boolean todayClosed) {
        List<WeekdayHours> days = java.util.Arrays.stream(java.time.DayOfWeek.values())
                .map(d -> new WeekdayHours(d, todayClosed && d == TODAY.getDayOfWeek()
                        ? DayHours.closedDay() : DayHours.open(LocalTime.of(8, 0), LocalTime.of(20, 0))))
                .toList();
        p.applyWorkingHours(BusinessHours.of(days, Map.of()));
    }

    @Test
    void semSemanaLojaAbertaHojeLiberaSoHoje() {
        Professional p = professional(OpenStatus.OPEN);
        assertTrue(p.isAgendaReleasedOn(TODAY));
        assertFalse(p.isAgendaReleasedOn(TODAY.plusDays(1)));
        assertFalse(p.isAgendaReleasedOn(TODAY.minusDays(1)));
    }

    @Test
    void semSemanaLojaFechadaOuSemLojaNaoLibera() {
        assertFalse(professional(OpenStatus.CLOSED).isAgendaReleasedOn(TODAY));
        assertFalse(professional(OpenStatus.TEMPORARILY_CLOSED).isAgendaReleasedOn(TODAY));
        assertFalse(professional(null).isAgendaReleasedOn(TODAY));
    }

    @Test
    void comSemanaValeOQueEleMontou() {
        Professional aberto = professional(OpenStatus.CLOSED);
        week(aberto, false);
        assertTrue(aberto.isAgendaReleasedOn(TODAY));
        assertTrue(aberto.isAgendaReleasedOn(TODAY.plusDays(3)));

        // fechou hoje na semana: a loja aberta nao libera (o encaixe recusaria fora do horario dele)
        Professional fechouHoje = professional(OpenStatus.OPEN);
        week(fechouHoje, true);
        assertFalse(fechouHoje.isAgendaReleasedOn(TODAY));
        assertTrue(fechouHoje.isAgendaReleasedOn(TODAY.plusDays(1)));
    }

    @Test
    void lojaAbertaSoValeParaHoje() {
        Professional p = professional(OpenStatus.OPEN);
        assertTrue(p.isStoreOpenOn(TODAY));
        assertFalse(p.isStoreOpenOn(TODAY.plusDays(1)));
        assertFalse(professional(OpenStatus.CLOSED).isStoreOpenOn(TODAY));
    }
}
