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

    @Test
    @org.junit.jupiter.api.DisplayName("closes_today: a hora dele no dia; na madrugada, a da vespera; Fora ou sem hora, null (PAR-19)")
    void closingTime() {
        Professional p = professional(OpenStatus.OPEN);
        p.applyWorkingHours(p.getWorkingHours().withOpenDay(TODAY, com.ospaulos.vupth.domain.establishment.valueObject.DayHours.open(java.time.LocalTime.of(18, 0), java.time.LocalTime.of(2, 0)), TODAY));
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.OFF);
        org.junit.jupiter.api.Assertions.assertNull(p.closingTimeAt(TODAY, java.time.LocalTime.of(19, 0)));
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalTime.of(2, 0), p.closingTimeAt(TODAY, java.time.LocalTime.of(19, 0)));
        org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalTime.of(2, 0), p.closingTimeAt(TODAY.plusDays(1), java.time.LocalTime.of(1, 0)));
        org.junit.jupiter.api.Assertions.assertNull(p.closingTimeAt(TODAY.plusDays(1), java.time.LocalTime.of(3, 0)));
    }

    @Test
    void toggleDesligadoFechaSoAqueleDiaEGanhaDaLojaAberta() {
        Professional p = professional(OpenStatus.OPEN);
        week(p, false);
        p.setAgendaClosedOn(TODAY);
        assertFalse(p.isAgendaReleasedOn(TODAY));
        assertTrue(p.isAgendaOpenOn(TODAY)); // quem ja agendou muda o horario
        assertFalse(p.isDayOffOn(TODAY)); // nao e folga: o cliente solicita
        assertTrue(p.isAgendaReleasedOn(TODAY.plusDays(1)));
        assertTrue(p.isAgendaReleasedOn(TODAY.plusDays(7)));
    }

    /** DEC-585: na loja com a fila fechada, hoje vira solicitar; Fora, de manha, segue agendando pela semana; so agenda ignora a fila. */
    @Test
    void filaFechadaNaLojaFechaHojeParaNovos() {
        Professional p = professional(OpenStatus.OPEN);
        week(p, false);
        p.setAcceptingNew(false);
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertFalse(p.isAgendaReleasedOn(TODAY));
        assertTrue(p.isAgendaReleasedOn(TODAY.plusDays(1)));

        p.setOperationMode(com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY);
        assertTrue(p.isAgendaReleasedOn(TODAY));

        p.setOperationMode(com.ospaulos.vupth.domain.professional.valueObject.OperationMode.QUEUE);
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.OFF);
        assertTrue(p.isAgendaReleasedOn(TODAY));
        p.setAcceptingNew(true);
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertTrue(p.isAgendaReleasedOn(TODAY));
    }

    /** DEC-582/587: so agenda, abrir a loja de novo libera hoje; voltar do intervalo nao; com fila, quem manda e o toggle da fila. */
    @Test
    void abrirALojaLiberaHojeDeQuemSoUsaAgenda() {
        Professional p = professional(OpenStatus.OPEN);
        p.setOperationMode(com.ospaulos.vupth.domain.professional.valueObject.OperationMode.AGENDA_ONLY);
        p.setAgendaClosedOn(TODAY);
        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.ON_BREAK);
        p.releaseAgendaOnOpening(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertFalse(p.isAgendaReleasedOn(TODAY));

        p.setWorkStatus(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.OFF);
        p.releaseAgendaOnOpening(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertTrue(p.isAgendaReleasedOn(TODAY));

        p.setOperationMode(com.ospaulos.vupth.domain.professional.valueObject.OperationMode.QUEUE);
        p.setAgendaClosedOn(TODAY);
        p.releaseAgendaOnOpening(com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus.WORKING);
        assertFalse(p.isAgendaReleasedOn(TODAY));
    }
}
