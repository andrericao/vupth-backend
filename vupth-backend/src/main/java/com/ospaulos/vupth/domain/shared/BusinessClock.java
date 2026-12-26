package com.ospaulos.vupth.domain.shared;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * Relogio de NEGOCIO — o fuso em que a loja "pensa" (BUG2b, 2026-07-26).
 *
 * <p>Horario de funcionamento ({@code opening_time}/{@code closing_time}) e horario de refeicao
 * ({@code fixed_start_time}) sao <b>relogio de parede</b>: "a loja abre 08:00" nao carrega offset
 * nenhum — 08:00 e 08:00 no fuso da loja. Por isso esses campos sao {@link LocalTime} (coluna
 * {@code TIME}) e nao {@code OffsetTime}: uma coluna {@code TIME} nao tem onde guardar offset, e o
 * Hibernate era obrigado a descartar o dele normalizando para UTC (gravava 12:00-03:00 como 15:00 e
 * devolvia "15:00Z" — o bug que o front-partner reportou).</p>
 *
 * <p><b>Fuso da loja (DEC-519):</b> cada loja tem o seu. Toda conta de uma loja usa a versao com {@link ZoneId}, com
 * {@code Establishment.zone()} ou {@code Professional.zone()}. A versao sem fuso e o relogio da OPERACAO (Brasilia): Painel,
 * campanhas, cobranca do app, termos e lembretes do app.</p>
 *
 * <p>Como o dado deixou de carregar offset, toda comparacao com "agora" (e todo recorte de "hoje")
 * precisa de um fuso explicito: e este. O produto e single-timezone; o fuso vem de
 * {@code vupth.timezone} (default {@code America/Sao_Paulo}) e e injetado no boot por
 * {@code BusinessClockConfig}. Entidades de dominio nao recebem injecao do Spring, por isso o
 * valor mora aqui como estado estatico configuravel.</p>
 */
public final class BusinessClock {

    /** Fuso de negocio default — usado tambem em teste, onde o Spring pode nao ter subido. */
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("America/Sao_Paulo");

    private static volatile ZoneId zone = DEFAULT_ZONE;

    /** So os testes trocam: a virada da meia-noite se testa com o relogio parado. */
    private static volatile java.time.Clock clock = java.time.Clock.systemUTC();

    private BusinessClock() {
    }

    /** Define o fuso de negocio (chamado uma vez no boot por {@code BusinessClockConfig}). */
    public static void configure(ZoneId newZone) {
        zone = newZone != null ? newZone : DEFAULT_ZONE;
    }

    /** Para o teste parar o relogio; {@code null} volta ao do sistema. */
    public static void useClock(java.time.Clock testClock) {
        clock = testClock != null ? testClock : java.time.Clock.systemUTC();
    }

    public static ZoneId zone() {
        return zone;
    }

    /** O fuso informado, ou o da operacao quando nao ha (profissional sem loja). */
    public static ZoneId orDefault(ZoneId storeZone) {
        return storeZone != null ? storeZone : zone;
    }

    /** O fuso de nome {@code id} (ex.: America/Manaus); o da operacao se o nome for nulo ou desconhecido. */
    public static ZoneId zoneOf(String id) {
        if (id == null || id.isBlank()) {
            return zone;
        }
        try {
            return ZoneId.of(id);
        } catch (java.time.DateTimeException e) {
            return zone;
        }
    }

    public static LocalTime nowTime(ZoneId storeZone) {
        return LocalTime.now(clock.withZone(orDefault(storeZone)));
    }

    /** O dia de hoje no fuso {@code storeZone}: vira a meia-noite de la. */
    public static LocalDate today(ZoneId storeZone) {
        return LocalDate.now(clock.withZone(orDefault(storeZone)));
    }

    public static LocalTime timeAt(OffsetDateTime at, ZoneId storeZone) {
        return at.atZoneSameInstant(orDefault(storeZone)).toLocalTime();
    }

    public static LocalDate dateAt(OffsetDateTime at, ZoneId storeZone) {
        return at.atZoneSameInstant(orDefault(storeZone)).toLocalDate();
    }

    public static OffsetDateTime at(LocalDate date, LocalTime time, ZoneId storeZone) {
        return date.atTime(time).atZone(orDefault(storeZone)).toOffsetDateTime();
    }

    public static OffsetDateTime startOfDay(LocalDate date, ZoneId storeZone) {
        return at(date, LocalTime.MIDNIGHT, storeZone);
    }

    public static OffsetDateTime endOfDayExclusive(LocalDate date, ZoneId storeZone) {
        return at(date.plusDays(1), LocalTime.MIDNIGHT, storeZone);
    }

    /** O instante escrito para uma pessoa ("14:30"), na hora da loja. */
    public static String format(OffsetDateTime at, java.time.format.DateTimeFormatter formatter, ZoneId storeZone) {
        return at.atZoneSameInstant(orDefault(storeZone)).format(formatter);
    }

    /** Os fusos do Brasil em que o dia comeca primeiro e acaba por ultimo: a folga de uma busca que junta lojas de fusos diferentes. */
    public static final ZoneId FIRST_DAY_ZONE = ZoneId.of("America/Noronha");
    public static final ZoneId LAST_DAY_ZONE = ZoneId.of("America/Rio_Branco");

    /** Hora de parede AGORA no fuso da operacao. */
    public static LocalTime nowTime() {
        return LocalTime.now(clock.withZone(zone));
    }

    /** Dia corrente no fuso da loja (o "hoje" das refeicoes: vira a meia-noite LOCAL, nao a UTC). */
    public static LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    /** Hora de parede que o instante {@code at} representa no fuso da loja. */
    public static LocalTime timeAt(OffsetDateTime at) {
        return at.atZoneSameInstant(zone).toLocalTime();
    }

    /** Dia (no fuso da loja) em que o instante {@code at} cai. */
    public static LocalDate dateAt(OffsetDateTime at) {
        return at.atZoneSameInstant(zone).toLocalDate();
    }

    /**
     * Instante correspondente ao relogio de parede {@code date}+{@code time} no fuso da loja —
     * caminho inverso de {@link #timeAt(OffsetDateTime)}. Em horario de verao/gap o
     * {@code ZonedDateTime} ja resolve pela regra do fuso.
     */
    public static OffsetDateTime at(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(zone).toOffsetDateTime();
    }

    /**
     * Inicio do dia {@code date} no fuso da loja — limite INFERIOR (inclusivo) de um filtro de
     * periodo ({@code dateFrom}).
     *
     * <p>Existe para que "dia" signifique a mesma coisa em todo filtro de periodo do sistema
     * (backlog #33, residuo do BUG2b). Quem monta a janela com
     * {@code date.atStartOfDay().atOffset(UTC)} faz o dia da loja comecar as <b>21h da vespera</b>
     * em {@code America/Sao_Paulo}: o atendimento das 22h cai no relatorio do dia seguinte, e quanto
     * mais tarde a loja fecha, mais o numero do dia mente.</p>
     */
    public static OffsetDateTime startOfDay(LocalDate date) {
        return at(date, LocalTime.MIDNIGHT);
    }

    /**
     * Inicio do dia SEGUINTE a {@code date} no fuso da loja — limite SUPERIOR (exclusivo) de um
     * filtro de periodo, que trata {@code dateTo} como dia inclusivo.
     *
     * <p>Meia-noite do dia seguinte em vez de {@code 23:59:59} de proposito: o limite exclusivo nao
     * tem buraco de um segundo nem depende da precisao da coluna.</p>
     */
    public static OffsetDateTime endOfDayExclusive(LocalDate date) {
        return at(date.plusDays(1), LocalTime.MIDNIGHT);
    }
}
