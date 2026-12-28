package com.ospaulos.vupth.domain.establishment.valueObject;

import com.ospaulos.vupth.domain.establishment.exception.InvalidBusinessHoursException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Horario de funcionamento da loja por dia (#2 — modelo do Andre, 16/09).
 *
 * <ul>
 *   <li>A semana tem os 7 dias, cada um com horario ou fechado ({@link DayHours}).</li>
 *   <li>Uma excecao vale para UMA data e ganha do dia da semana; tambem pode ser "fechado".</li>
 *   <li>O horario de uma data e a excecao dela, senao o dia da semana: nenhuma data fica sem definicao.</li>
 *   <li>O passado e documento: excecao so se cria ou remove de hoje em diante.</li>
 *   <li>Trocar a semana mantem as excecoes ja marcadas.</li>
 * </ul>
 * Loja que ainda nao definiu fica "nao configurada" (semana vazia): nenhum horario e inventado, e
 * nesse estado qualquer hora vale — o comportamento de hoje de loja sem horario.
 * Imutavel: toda mudanca devolve uma nova instancia.
 */
public final class BusinessHours {

    private final Map<DayOfWeek, DayHours> week;
    private final TreeMap<LocalDate, DayHours> exceptions;

    private BusinessHours(Map<DayOfWeek, DayHours> week, Map<LocalDate, DayHours> exceptions) {
        Map<DayOfWeek, DayHours> copy = new EnumMap<>(DayOfWeek.class);
        copy.putAll(week);
        this.week = Collections.unmodifiableMap(copy);
        this.exceptions = new TreeMap<>(exceptions);
    }

    public static BusinessHours notConfigured() {
        return new BusinessHours(new EnumMap<>(DayOfWeek.class), Map.of());
    }

    public static BusinessHours weekly(List<WeekdayHours> days) {
        return new BusinessHours(fullWeek(days), Map.of());
    }

    /** O horario unico antigo aplicado aos 7 dias. */
    public static BusinessHours everyDay(DayHours hours) {
        Map<DayOfWeek, DayHours> week = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            week.put(day, hours);
        }
        return new BusinessHours(week, Map.of());
    }

    /**
     * Reconstroi o que ja esta gravado (semana vazia = nao configurada; excecoes passadas incluidas,
     * sao documento). Sem a checagem de data: quem grava ja passou por ela.
     */
    public static BusinessHours of(Collection<WeekdayHours> days, Map<LocalDate, DayHours> exceptions) {
        Map<DayOfWeek, DayHours> week = days == null || days.isEmpty()
                ? new EnumMap<>(DayOfWeek.class)
                : fullWeek(List.copyOf(days));
        return new BusinessHours(week, exceptions == null ? Map.of() : exceptions);
    }

    public BusinessHours withWeek(List<WeekdayHours> days) {
        return new BusinessHours(fullWeek(days), exceptions);
    }

    public BusinessHours withException(LocalDate date, DayHours hours, LocalDate today) {
        requireConfigured();
        requireNotPast(date, today);
        if (hours == null) {
            throw new InvalidBusinessHoursException("A exceção precisa de horário ou de fechado");
        }
        Map<LocalDate, DayHours> next = new TreeMap<>(exceptions);
        next.put(date, hours);
        return new BusinessHours(week, next);
    }

    /**
     * abrir-dia-sem-semana: abre uma data mesmo sem a semana montada. A semana continua vazia ({@link #isConfigured()} falso), entao
     * abrir o dia nao disponibiliza a agenda; o dia aberto passa a valer quando a semana for montada.
     */
    public BusinessHours withOpenDay(LocalDate date, DayHours hours, LocalDate today) {
        requireNotPast(date, today);
        if (hours == null) {
            throw new InvalidBusinessHoursException("O dia aberto precisa de horário");
        }
        Map<LocalDate, DayHours> next = new TreeMap<>(exceptions);
        next.put(date, hours);
        return new BusinessHours(week, next);
    }

    public BusinessHours withoutException(LocalDate date, LocalDate today) {
        requireNotPast(date, today);
        Map<LocalDate, DayHours> next = new TreeMap<>(exceptions);
        next.remove(date);
        return new BusinessHours(week, next);
    }

    public boolean isConfigured() {
        return !week.isEmpty();
    }

    /** O horario da data (excecao, senao o dia da semana), ou {@code null} se nao ha nem uma nem outro. */
    public DayHours on(LocalDate date) {
        DayHours exception = exceptions.get(date);
        return exception != null ? exception : week.get(date.getDayOfWeek());
    }

    public boolean hasExceptionOn(LocalDate date) {
        return exceptions.containsKey(date);
    }

    /**
     * A hora de parede {@code time} da data {@code date} esta dentro do horario? Considera a madrugada
     * de uma virada de meia-noite aberta na vespera. Sem semana, so a data aberta a mao tem horario (DEC-484); o resto, sempre dentro.
     */
    public boolean isWithin(LocalDate date, LocalTime time) {
        DayHours day = on(date);
        if (day == null) { // sem a semana e sem a data aberta a mao: qualquer hora
            return true;
        }
        DayHours before = on(date.minusDays(1));
        return day.coversSameDay(time) || (before != null && before.spillsInto(time));
    }

    /** A semana na ordem de segunda a domingo (vazia se nao configurada). */
    public List<WeekdayHours> week() {
        return week.entrySet().stream().map(e -> new WeekdayHours(e.getKey(), e.getValue())).toList();
    }

    /** Excecoes de {@code from} em diante, em ordem de data. */
    public Map<LocalDate, DayHours> exceptionsFrom(LocalDate from) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(exceptions.tailMap(from, true)));
    }

    /** Todas as excecoes gravadas, passadas incluidas (para persistir). */
    public Map<LocalDate, DayHours> allExceptions() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(exceptions));
    }

    /**
     * O horario que vale de fato para um profissional (agenda-do-profissional): dia a dia, a intersecao do
     * horario da loja com o dele. Quem nao configurou a semana so recorta as datas que abriu a mao (DEC-484/485).
     */
    public static BusinessHours effective(BusinessHours store, BusinessHours professional) {
        if (professional == null || !professional.isConfigured()) {
            BusinessHours base = store == null ? notConfigured() : store;
            if (professional == null || professional.exceptions.isEmpty()) {
                return base;
            }
            Map<LocalDate, DayHours> opened = new TreeMap<>(base.exceptions);
            professional.exceptions.forEach((date, hours) -> opened.put(date, DayHours.intersect(base.on(date), hours)));
            return new BusinessHours(base.week, opened);
        }
        if (store == null || !store.isConfigured()) {
            return professional;
        }
        Map<DayOfWeek, DayHours> week = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek day : DayOfWeek.values()) {
            week.put(day, DayHours.intersect(store.week.get(day), professional.week.get(day)));
        }
        Map<LocalDate, DayHours> exceptions = new TreeMap<>();
        java.util.Set<LocalDate> dates = new java.util.TreeSet<>(store.exceptions.keySet());
        dates.addAll(professional.exceptions.keySet());
        for (LocalDate date : dates) {
            exceptions.put(date, DayHours.intersect(store.on(date), professional.on(date)));
        }
        return new BusinessHours(week, exceptions);
    }

    /** O dia da semana (null se nao configurado). */
    public DayHours onWeekday(DayOfWeek day) {
        return week.get(day);
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new InvalidBusinessHoursException(
                    "Defina primeiro o horário da semana; só depois as exceções por data");
        }
    }

    private static void requireNotPast(LocalDate date, LocalDate today) {
        if (date == null) {
            throw new InvalidBusinessHoursException("A exceção precisa de uma data");
        }
        if (date.isBefore(today)) {
            throw new InvalidBusinessHoursException(
                    "O passado é documento: não se altera o horário de " + date);
        }
    }

    private static Map<DayOfWeek, DayHours> fullWeek(List<WeekdayHours> days) {
        if (days == null) {
            throw new InvalidBusinessHoursException("A semana precisa dos 7 dias");
        }
        Map<DayOfWeek, DayHours> week = new EnumMap<>(DayOfWeek.class);
        for (WeekdayHours entry : days) {
            if (entry == null || entry.day() == null || entry.hours() == null) {
                throw new InvalidBusinessHoursException("Cada dia da semana precisa do nome e do horário (ou fechado)");
            }
            if (week.put(entry.day(), entry.hours()) != null) {
                throw new InvalidBusinessHoursException("Dia repetido na semana: " + entry.day());
            }
        }
        if (week.size() != DayOfWeek.values().length) {
            throw new InvalidBusinessHoursException(
                    "A semana precisa dos 7 dias — vieram " + week.size());
        }
        return week;
    }

    /**
     * O horario que o "Repetir" do abrir-em-dia-fechado oferece: o do ultimo dia aberto a parte (hoje incluido); sem nenhum, o do
     * ultimo dia aberto da semana. Nulo = nao ha.
     */
    public DayHours lastOpenDay(LocalDate today) {
        DayHours last = exceptions.entrySet().stream()
                .filter(e -> !e.getKey().isAfter(today) && !e.getValue().closed())
                .max(Map.Entry.comparingByKey()).map(Map.Entry::getValue).orElse(null);
        for (int i = 1; last == null && isConfigured() && i <= 7; i++) {
            DayHours day = onWeekday(today.minusDays(i).getDayOfWeek());
            last = day.closed() ? null : day;
        }
        return last;
    }
}
