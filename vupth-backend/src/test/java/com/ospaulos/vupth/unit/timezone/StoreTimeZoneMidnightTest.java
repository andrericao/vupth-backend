package com.ospaulos.vupth.unit.timezone;

import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.service.ClosingTimeMath;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.model.ProfessionalInterval;
import com.ospaulos.vupth.domain.queue.service.QueueUtils;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bateria da DEC-519: lojas em Brasilia, Manaus, Rio Branco e Noronha, com o relogio parado perto da meia-noite. O instante base,
 * 25/12 02:30 UTC, e 23:30 do dia 24 em Sao Paulo, 22:30 em Manaus, 21:30 em Rio Branco e 00:30 do dia 25 em Noronha.
 */
class StoreTimeZoneMidnightTest {

    private static final String BASE = "2026-12-25T02:30:00Z";

    @AfterEach
    void systemClock() {
        BusinessClock.useClock(null);
    }

    private static void nowIs(String instant) {
        BusinessClock.useClock(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private static Establishment store(String zone, String opens, String closes) {
        Establishment e = new Establishment();
        e.setTimeZone(zone);
        e.applySingleWindow(LocalTime.parse(opens), LocalTime.parse(closes));
        return e;
    }

    private static Professional professionalOf(Establishment store) {
        Professional p = new Professional(new BaseUser("p@x.com"));
        p.setEstablishment(store);
        return p;
    }

    private static OffsetDateTime utc(String instant) {
        return OffsetDateTime.parse(instant);
    }

    // ── o "hoje" ────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @DisplayName("o 'hoje' vira em Noronha e ainda nao virou nas outras")
    @CsvSource({
            "America/Sao_Paulo,  2026-12-24, 23:30",
            "America/Manaus,     2026-12-24, 22:30",
            "America/Rio_Branco, 2026-12-24, 21:30",
            "America/Eirunepe,   2026-12-24, 21:30",
            "America/Noronha,    2026-12-25, 00:30"})
    void today(String zone, LocalDate day, LocalTime time) {
        nowIs(BASE);
        assertThat(BusinessClock.today(ZoneId.of(zone))).isEqualTo(day);
        assertThat(BusinessClock.nowTime(ZoneId.of(zone))).isEqualTo(time);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("o dia da loja comeca e acaba na meia-noite de la")
    @CsvSource({
            "America/Sao_Paulo,  2026-12-24T03:00:00Z",
            "America/Manaus,     2026-12-24T04:00:00Z",
            "America/Rio_Branco, 2026-12-24T05:00:00Z",
            "America/Eirunepe,   2026-12-24T05:00:00Z",
            "America/Noronha,    2026-12-24T02:00:00Z"})
    void dayBounds(String zone, String start) {
        LocalDate day = LocalDate.of(2026, 12, 24);
        ZoneId z = ZoneId.of(zone);
        assertThat(BusinessClock.startOfDay(day, z).toInstant()).isEqualTo(Instant.parse(start));
        assertThat(BusinessClock.endOfDayExclusive(day, z).toInstant()).isEqualTo(Instant.parse(start).plusSeconds(24 * 3600));
    }

    @Test
    @DisplayName("horario especial do dia 25: ja vale em Noronha, ainda nao em Sao Paulo")
    void exceptionOfTheDay() {
        nowIs(BASE);
        LocalDate christmas = LocalDate.of(2026, 12, 25);
        for (String zone : List.of("America/Noronha", "America/Sao_Paulo")) {
            Establishment e = store(zone, "09:00", "18:00");
            e.applyBusinessHours(e.getBusinessHours().withException(christmas, DayHours.open(LocalTime.of(10, 0), LocalTime.of(12, 0)),
                    LocalDate.of(2026, 12, 24)));
            assertThat(e.todayOpens()).as(zone).isEqualTo(zone.endsWith("Noronha") ? LocalTime.of(10, 0) : LocalTime.of(9, 0));
        }
    }

    @Test
    @DisplayName("a proxima abertura: hoje em Noronha, amanha em Sao Paulo, e e o mesmo dia 25")
    void nextOpening() {
        nowIs(BASE);
        for (String zone : List.of("America/Noronha", "America/Sao_Paulo", "America/Manaus", "America/Rio_Branco")) {
            assertThat(store(zone, "09:00", "18:00").nextOpening().date()).as(zone).isEqualTo(LocalDate.of(2026, 12, 25));
        }
        // 12:30 UTC: 09:30 em Sao Paulo (ja abriu), 08:30 em Manaus (abre hoje)
        nowIs("2026-12-24T12:30:00Z");
        assertThat(store("America/Sao_Paulo", "09:00", "18:00").nextOpening().date()).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(store("America/Manaus", "09:00", "18:00").nextOpening().date()).isEqualTo(LocalDate.of(2026, 12, 24));
    }

    // ── aberta, fechada e marcacao as 23:30 e 00:30 ─────────────

    @ParameterizedTest(name = "{0} {1}-{2}")
    @DisplayName("o mesmo instante cabe ou nao conforme o relogio da loja")
    @CsvSource({
            "America/Sao_Paulo,  08:00, 23:00, false", // 23:30, ja fechou
            "America/Manaus,     08:00, 23:00, true",  // 22:30
            "America/Rio_Branco, 08:00, 23:00, true",  // 21:30
            "America/Noronha,    08:00, 23:00, false", // 00:30
            "America/Sao_Paulo,  18:00, 02:00, true",  // vira a meia-noite: 23:30
            "America/Noronha,    18:00, 02:00, true",  // 00:30, ainda no expediente da vespera
            "America/Rio_Branco, 22:00, 02:00, false", // 21:30, ainda nao abriu
            "America/Noronha,    00:15, 08:00, true",  // abre logo depois da meia-noite
            "America/Sao_Paulo,  00:15, 08:00, false"})
    void withinHours(String zone, String opens, String closes, boolean expected) {
        assertThat(store(zone, opens, closes).isWithinBusinessHours(utc(BASE))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("fecha as 23:45: o fechamento e na hora de la, e o de ontem nao se confunde com o de hoje")
    @CsvSource({
            "America/Sao_Paulo,  2026-12-25T02:45:00Z, 2026-12-24T02:45:00Z",
            "America/Manaus,     2026-12-25T03:45:00Z, 2026-12-24T03:45:00Z",
            "America/Rio_Branco, 2026-12-25T04:45:00Z, 2026-12-24T04:45:00Z",
            "America/Noronha,    2026-12-26T01:45:00Z, 2026-12-25T01:45:00Z"})
    void closingInstants(String zone, String next, String last) {
        Establishment e = store(zone, "08:00", "23:45");
        assertThat(ClosingTimeMath.nextClosingInstant(e, utc(BASE)).toInstant()).isEqualTo(Instant.parse(next));
        assertThat(ClosingTimeMath.mostRecentClosingInstant(e, utc(BASE)).toInstant()).isEqualTo(Instant.parse(last));
    }

    @Test
    @DisplayName("fecha as 00:30, depois da meia-noite: fecha no dia seguinte da loja")
    void closesAfterMidnight() {
        assertThat(ClosingTimeMath.nextClosingInstant(store("America/Manaus", "10:00", "00:30"), utc(BASE)).toInstant())
                .isEqualTo(Instant.parse("2026-12-25T04:30:00Z"));
        assertThat(ClosingTimeMath.nextClosingInstant(store("America/Sao_Paulo", "10:00", "00:30"), utc(BASE)).toInstant())
                .isEqualTo(Instant.parse("2026-12-25T03:30:00Z"));
    }

    // ── agenda do profissional ──────────────────────────────────

    @Test
    @DisplayName("a loja aberta hoje libera so o hoje dela: em Noronha ja e dia 25")
    void openStoreReleasesItsOwnToday() {
        nowIs(BASE);
        LocalDate eve = LocalDate.of(2026, 12, 24);
        for (String zone : List.of("America/Noronha", "America/Sao_Paulo")) {
            Establishment e = store(zone, "00:00", "00:00");
            e.setOpenStatus(OpenStatus.OPEN);
            Professional p = professionalOf(e);
            boolean noronha = zone.endsWith("Noronha");
            assertThat(p.isAgendaReleasedOn(eve)).as(zone).isEqualTo(!noronha);
            assertThat(p.isAgendaReleasedOn(eve.plusDays(1))).as(zone).isEqualTo(noronha);
        }
    }

    @Test
    @DisplayName("profissional sem loja: o relogio da operacao")
    void withoutStore() {
        assertThat(new Professional(new BaseUser("s@x.com")).zone()).isEqualTo(BusinessClock.zone());
    }

    // ── refeicao e pausa ────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @DisplayName("almoco as 12:00 e o meio-dia da loja: o horario marcado em cima dele vai para o fim dele")
    @CsvSource({
            "America/Sao_Paulo,  15:00",
            "America/Manaus,     16:00",
            "America/Rio_Branco, 17:00",
            "America/Noronha,    14:00"})
    void lunchAtTheStoreNoon(String zone, String noonUtc) {
        Professional p = professionalOf(store(zone, "08:00", "20:00"));
        var lunch = ProfessionalInterval.createRecurring(p, 60, LocalTime.NOON, "WEEKDAYS", "almoco");
        OffsetDateTime noon = utc("2026-12-24T" + noonUtc + ":00Z");
        assertThat(QueueUtils.pushPastBreaks(noon.plusMinutes(10), 30, List.of(lunch)).toInstant())
                .isEqualTo(noon.plusHours(1).toInstant());
        assertThat(QueueUtils.pushPastBreaks(noon.plusHours(1), 30, List.of(lunch)).toInstant())
                .isEqualTo(noon.plusHours(1).toInstant());
    }

    @Test
    @DisplayName("refeicao feita as 23:30 de Sao Paulo: conta no dia 24 la e no dia 25 em Noronha")
    void mealDay() {
        for (String zone : List.of("America/Noronha", "America/Sao_Paulo")) {
            var meal = ProfessionalInterval.createRecurring(professionalOf(store(zone, "08:00", "20:00")), 30,
                    LocalTime.of(21, 0), "WEEKDAYS", "janta");
            meal.setActualEndTime(utc(BASE));
            assertThat(meal.isDoneOn(LocalDate.of(2026, 12, 25))).as(zone).isEqualTo(zone.endsWith("Noronha"));
            assertThat(meal.isDoneOn(LocalDate.of(2026, 12, 24))).as(zone).isEqualTo(!zone.endsWith("Noronha"));
        }
    }

    // ── nome do fuso ────────────────────────────────────────────

    @Test
    @DisplayName("fuso nulo, vazio ou desconhecido: o da operacao, sem erro")
    void unknownZone() {
        assertThat(BusinessClock.zoneOf(null)).isEqualTo(BusinessClock.zone());
        assertThat(BusinessClock.zoneOf(" ")).isEqualTo(BusinessClock.zone());
        assertThat(BusinessClock.zoneOf("America/Nenhures")).isEqualTo(BusinessClock.zone());
        assertThat(new Establishment().zone()).isEqualTo(BusinessClock.DEFAULT_ZONE);
        assertThat(BusinessHours.notConfigured().isConfigured()).isFalse();
    }
}
