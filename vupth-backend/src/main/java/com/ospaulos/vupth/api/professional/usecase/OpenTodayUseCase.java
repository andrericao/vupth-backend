package com.ospaulos.vupth.api.professional.usecase;

import com.ospaulos.vupth.api.professional.dto.request.OpenTodayRequest;
import com.ospaulos.vupth.api.professional.dto.request.UpdateProfessionalStatusRequest;
import com.ospaulos.vupth.api.professional.dto.response.OpenTodayResponse;
import com.ospaulos.vupth.domain.attendance.cut.service.CutRequestService;
import com.ospaulos.vupth.domain.establishment.exception.InvalidBusinessHoursException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.interval.valueObject.IntervalType;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalHoursOutsideEstablishmentException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotAffiliatedException;
import com.ospaulos.vupth.domain.professional.exception.ProfessionalNotFoundException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.model.ProfessionalInterval;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.valueObject.OperationMode;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Abrir a loja num dia fechado (DEC-473/476): numa chamada so, o horario e as refeicoes de HOJE, a agenda, a fila (se ele
 * trabalha com fila) e "Trabalhando". A semana, dele e da loja, nao muda. Tudo ou nada.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OpenTodayUseCase {

    static final String LUNCH = "Almoço";
    static final String DINNER = "Jantar";
    /** Refeicao recorrente que comeca antes disto e o almoco; dai em diante, o jantar. */
    private static final LocalTime DINNER_FROM = LocalTime.of(15, 0);

    private final ProfessionalRepository professionalRepository;
    private final EstablishmentRepository establishmentRepository;
    private final ProfessionalIntervalRepository intervalRepository;
    private final CutRequestService cutRequestService;
    private final UpdateProfessionalStatusUseCase statusUseCase;

    public record Result(OpenTodayResponse response, UUID establishmentId) {}

    @Transactional(readOnly = true)
    public OpenTodayResponse get(UUID professionalId) {
        return describe(load(professionalId));
    }

    /** A hora em que o dia de hoje fecha, ou nulo. Aqui, e nao no controlador: a semana dele so carrega dentro da transacao. */
    @Transactional(readOnly = true)
    public java.time.LocalTime closesToday(UUID professionalId) {
        Professional professional = load(professionalId);
        return professional.closingTimeAt(BusinessClock.today(professional.zone()), BusinessClock.nowTime(professional.zone()));
    }

    @Transactional
    public Result open(UUID professionalId, OpenTodayRequest request) {
        Professional professional = load(professionalId);
        ZoneId zone = professional.zone();
        LocalDate today = BusinessClock.today(zone);
        Establishment store = professional.getEstablishment();
        if (store == null) {
            throw new ProfessionalNotAffiliatedException(professionalId);
        }
        DayHours hours = DayHours.open(request.opens(), request.closes());
        requireStillOpen(today, hours, zone);
        requireMealsInside(today, hours, request, zone);

        openStoreToday(store, today, hours);
        professional.applyWorkingHours(professional.getWorkingHours().withOpenDay(today, hours, today));
        applyMeals(professional, today, hours, request);
        professional.setAgendaClosedOn(null); // DEC-582: ele confirmou que abrir libera a agenda de hoje
        if (professional.getOperationMode() != OperationMode.AGENDA_ONLY) {
            professional.setAcceptingNew(true);
        }
        professionalRepository.save(professional);
        // As travas de sempre (termos, conta, servico) valem aqui: recusou, nada do dia e gravado.
        statusUseCase.execute(professionalId, new UpdateProfessionalStatusRequest(ProfessionalStatus.WORKING));
        cutRequestService.expireRequestsForOpenedDays(professionalId);
        log.info("[OpenToday] open — professional={} establishment={} date={}", professionalId, store.getId(), today);
        return new Result(describe(professional), store.getId());
    }

    /**
     * O toggle "Agenda liberada" de hoje (DEC-583), de quem so usa agenda (DEC-585). Desligar fecha so hoje e so para clientes novos: o dia passa a "solicitar" e
     * quem ja agendou continua. Ligar desfaz isso; nao abre dia fechado (para isso, {@link #open}).
     */
    @Transactional
    public OpenTodayResponse releaseAgenda(UUID professionalId, boolean released) {
        Professional professional = load(professionalId);
        if (professional.getOperationMode() != OperationMode.AGENDA_ONLY) {
            throw new com.ospaulos.vupth.domain.professional.exception.AgendaToggleWithQueueException();
        }
        professional.setAgendaClosedOn(released ? null : BusinessClock.today(professional.zone()));
        professionalRepository.save(professional);
        if (released) {
            cutRequestService.expireRequestsForOpenedDays(professionalId); // quem solicitou agora agenda direto
        }
        log.info("[OpenToday] releaseAgenda — professional={} released={}", professionalId, released);
        return describe(professional);
    }

    private static void requireStillOpen(LocalDate today, DayHours hours, ZoneId zone) {
        boolean endsTomorrow = hours.crossesMidnight() || hours.isAllDay();
        OffsetDateTime end = BusinessClock.at(endsTomorrow ? today.plusDays(1) : today, hours.closes(), zone);
        if (!end.isAfter(OffsetDateTime.now())) {
            throw new InvalidBusinessHoursException("O horário de fechamento de hoje já passou");
        }
    }

    /**
     * DEC-159: quem abre a loja e o dono ou o primeiro profissional. Dia em que a semana da loja fecha: hoje ela abre no horario
     * pedido, e um segundo profissional so alarga. Dia em que ela abre: o horario dele tem de caber no dela, como sempre.
     */
    private void openStoreToday(Establishment store, LocalDate today, DayHours hours) {
        BusinessHours storeHours = store.getBusinessHours();
        if (!storeHours.isConfigured() || storeHours.on(today).contains(hours)) {
            return;
        }
        if (!storeHours.on(today).closed() && !storeHours.onWeekday(today.getDayOfWeek()).closed()) {
            throw new ProfessionalHoursOutsideEstablishmentException(today.toString());
        }
        store.applyBusinessHours(storeHours.withException(today, DayHours.union(storeHours.on(today), hours), today));
        establishmentRepository.save(store);
    }

    private static void requireMealsInside(LocalDate today, DayHours hours, OpenTodayRequest request, ZoneId zone) {
        for (OpenTodayRequest.Meal meal : new OpenTodayRequest.Meal[]{request.lunch(), request.dinner()}) {
            if (meal == null) {
                continue;
            }
            if (meal.start().equals(meal.end())) {
                throw new InvalidBusinessHoursException("A refeição precisa terminar depois de começar");
            }
            if (!hours.fits(meal.start(), minutes(meal))) {
                throw new InvalidBusinessHoursException("A refeição precisa caber no horário de hoje");
            }
        }
        if (request.lunch() != null && request.dinner() != null) {
            OffsetDateTime lunch = startOf(today, hours, request.lunch(), zone);
            OffsetDateTime dinner = startOf(today, hours, request.dinner(), zone);
            if (lunch.isBefore(dinner.plusMinutes(minutes(request.dinner())))
                    && dinner.isBefore(lunch.plusMinutes(minutes(request.lunch())))) {
                throw new InvalidBusinessHoursException("O almoço e o jantar não podem se cruzar");
            }
        }
    }

    /**
     * As refeicoes de hoje. A recorrente igual a pedida fica (com o "iniciar" dela); a diferente e pulada so hoje e a pedida
     * entra como pausa so de hoje. Abrir de novo no mesmo dia troca as pausas que esta rota criou. Refeicao ja feita nao muda.
     */
    private void applyMeals(Professional professional, LocalDate today, DayHours hours, OpenTodayRequest request) {
        List<ProfessionalInterval> all = intervalRepository.findByProfessional_Id(professional.getId());
        for (ProfessionalInterval old : all) {
            if (isMealOfDay(old) && BusinessClock.dateAt(old.getStartTime(), professional.zone()).equals(today) && old.getActualStartTime() == null) {
                professional.getIntervals().remove(old); // fora da colecao, senao o cascade a regrava
                intervalRepository.delete(old);
            }
        }
        boolean lunchKept = false;
        boolean dinnerKept = false;
        for (ProfessionalInterval recurring : all) {
            if (recurring.getIntervalType() != IntervalType.RECURRENT || recurring.getFixedStartTime() == null
                    || recurring.isStartedOn(today) || recurring.isDoneOn(today)) {
                continue;
            }
            boolean isLunch = !lunchKept && same(recurring, request.lunch());
            boolean isDinner = !isLunch && !dinnerKept && same(recurring, request.dinner());
            lunchKept |= isLunch;
            dinnerKept |= isDinner;
            if (isLunch || isDinner) {
                recurring.unskipOn(today);
            } else {
                recurring.skipOn(today);
            }
            intervalRepository.save(recurring);
        }
        if (!lunchKept) {
            addMeal(professional, today, hours, request.lunch(), LUNCH);
        }
        if (!dinnerKept) {
            addMeal(professional, today, hours, request.dinner(), DINNER);
        }
    }

    private void addMeal(Professional professional, LocalDate today, DayHours hours, OpenTodayRequest.Meal meal, String name) {
        if (meal != null) {
            professional.getIntervals().add(intervalRepository.save(ProfessionalInterval.createUnexpected(
                    professional, minutes(meal), startOf(today, hours, meal, professional.zone()), name)));
        }
    }

    private static boolean same(ProfessionalInterval recurring, OpenTodayRequest.Meal meal) {
        return meal != null && recurring.getFixedStartTime().equals(meal.start())
                && Integer.valueOf(minutes(meal)).equals(recurring.getDurationMinutes());
    }

    private static boolean isMealOfDay(ProfessionalInterval interval) {
        return interval.getIntervalType() == IntervalType.UNEXPECTED && interval.getStartTime() != null
                && (LUNCH.equals(interval.getDescription()) || DINNER.equals(interval.getDescription()));
    }

    private static int minutes(OpenTodayRequest.Meal meal) {
        long minutes = Duration.between(meal.start(), meal.end()).toMinutes();
        return (int) (minutes < 0 ? minutes + Duration.ofDays(1).toMinutes() : minutes);
    }

    /** Na virada da meia-noite, a refeicao antes da hora de abrir e da madrugada seguinte. */
    private static OffsetDateTime startOf(LocalDate today, DayHours hours, OpenTodayRequest.Meal meal, ZoneId zone) {
        boolean afterMidnight = hours.crossesMidnight() && meal.start().isBefore(hours.opens());
        return BusinessClock.at(afterMidnight ? today.plusDays(1) : today, meal.start(), zone);
    }

    private OpenTodayResponse describe(Professional professional) {
        ZoneId zone = professional.zone();
        LocalDate today = BusinessClock.today(zone);
        DayHours effective = professional.getEffectiveHours().on(today);
        List<ProfessionalInterval> intervals = intervalRepository.findByProfessional_Id(professional.getId());
        return new OpenTodayResponse(today, effective != null && effective.closed(),
                professional.getWorkStatus(), professional.getOperationMode(),
                Boolean.TRUE.equals(professional.getAcceptingNew()), professional.isAgendaReleasedOn(today), professional.hasClosedAgendaOn(today),
                professional.closingTimeAt(today, BusinessClock.nowTime(zone)),
                lastHours(professional.getWorkingHours(), today), lastMeal(intervals, LUNCH, zone), lastMeal(intervals, DINNER, zone));
    }

    /** O ultimo dia que ele abriu a parte (hoje incluido); sem nenhum, o ultimo dia aberto da semana dele. */
    private static OpenTodayResponse.Hours lastHours(BusinessHours own, LocalDate today) {
        DayHours last = own.allExceptions().entrySet().stream()
                .filter(e -> !e.getKey().isAfter(today) && !e.getValue().closed())
                .max(Map.Entry.comparingByKey()).map(Map.Entry::getValue).orElse(null);
        for (int i = 1; last == null && own.isConfigured() && i <= 7; i++) {
            DayHours day = own.onWeekday(today.minusDays(i).getDayOfWeek());
            last = day.closed() ? null : day;
        }
        return last == null ? null : new OpenTodayResponse.Hours(last.opens(), last.closes());
    }

    /** A ultima pausa do dia com esse nome; sem nenhuma, a refeicao recorrente dele. */
    private static OpenTodayResponse.Meal lastMeal(List<ProfessionalInterval> intervals, String name, ZoneId zone) {
        return intervals.stream()
                .filter(i -> isMealOfDay(i) && name.equals(i.getDescription()) && i.getDurationMinutes() != null)
                .max(Comparator.comparing(ProfessionalInterval::getStartTime))
                .map(i -> meal(BusinessClock.timeAt(i.getStartTime(), zone), i.getDurationMinutes()))
                .orElseGet(() -> intervals.stream()
                        .filter(i -> i.getIntervalType() == IntervalType.RECURRENT && i.getFixedStartTime() != null
                                && i.getDurationMinutes() != null
                                && LUNCH.equals(name) == i.getFixedStartTime().isBefore(DINNER_FROM))
                        .min(Comparator.comparing(ProfessionalInterval::getFixedStartTime))
                        .map(i -> meal(i.getFixedStartTime(), i.getDurationMinutes())).orElse(null));
    }

    private static OpenTodayResponse.Meal meal(LocalTime start, int minutes) {
        return new OpenTodayResponse.Meal(start, start.plusMinutes(minutes));
    }

    private Professional load(UUID professionalId) {
        return professionalRepository.findByIdWithBaseUserAndEstablishment(professionalId)
                .orElseThrow(() -> new ProfessionalNotFoundException(professionalId));
    }
}
