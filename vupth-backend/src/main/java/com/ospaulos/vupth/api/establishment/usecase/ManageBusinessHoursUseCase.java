package com.ospaulos.vupth.api.establishment.usecase;

import com.ospaulos.vupth.api.establishment.dto.request.DateHoursRequest;
import com.ospaulos.vupth.api.establishment.dto.request.OpenStoreTodayRequest;
import com.ospaulos.vupth.api.establishment.dto.request.WeeklyHoursRequest;
import com.ospaulos.vupth.api.establishment.dto.response.BusinessHoursResponse;
import com.ospaulos.vupth.api.establishment.dto.response.OpenStoreTodayResponse;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentNotFoundException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.BusinessHours;
import com.ospaulos.vupth.domain.establishment.valueObject.DayHours;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Horario por dia (#2): leitura publica e as tres escritas do dono (semana inteira, excecao de uma
 * data, remover excecao). As regras moram no {@link BusinessHours}; aqui so se carrega, aplica e grava.
 * "Hoje" e o dia da LOJA ({@link BusinessClock}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ManageBusinessHoursUseCase {

    private final EstablishmentRepository repository;

    @Transactional(readOnly = true)
    public BusinessHoursResponse get(UUID establishmentId) {
        Establishment establishment = repository.findById(establishmentId)
                .orElseThrow(() -> new EstablishmentNotFoundException(establishmentId));
        return BusinessHoursResponse.from(establishment.getBusinessHours(), BusinessClock.today(establishment.zone()),
                establishment.getTimeZone());
    }

    @Transactional
    public BusinessHoursResponse replaceWeek(UUID ownerId, UUID establishmentId, WeeklyHoursRequest request) {
        log.info("[BusinessHours] replaceWeek — establishment={} owner={}", establishmentId, ownerId);
        return change(ownerId, establishmentId, (hours, today) -> hours.withWeek(request.toWeek()));
    }

    @Transactional
    public BusinessHoursResponse putDate(UUID ownerId, UUID establishmentId, LocalDate date, DateHoursRequest request) {
        log.info("[BusinessHours] putDate — establishment={} owner={} date={}", establishmentId, ownerId, date);
        return change(ownerId, establishmentId,
                (hours, today) -> hours.withException(date, request.toDayHours(), today));
    }

    @Transactional
    public void deleteDate(UUID ownerId, UUID establishmentId, LocalDate date) {
        log.info("[BusinessHours] deleteDate — establishment={} owner={} date={}", establishmentId, ownerId, date);
        change(ownerId, establishmentId, (hours, today) -> hours.withoutException(date, today));
    }

    /** O dia de hoje da loja, no fuso dela, so para o dono (DEC-487). */
    @Transactional(readOnly = true)
    public OpenStoreTodayResponse getToday(UUID ownerId, UUID establishmentId) {
        return OpenStoreTodayResponse.from(owned(ownerId, establishmentId));
    }

    /** O dono define o horario de hoje sem ser ele a atender (DEC-487). A semana nao muda. */
    @Transactional
    public OpenStoreTodayResponse openToday(UUID ownerId, UUID establishmentId, OpenStoreTodayRequest request) {
        log.info("[BusinessHours] openToday — establishment={} owner={}", establishmentId, ownerId);
        DayHours day = DayHours.open(request.opens(), request.closes());
        Establishment store = owned(ownerId, establishmentId);
        day.requireStillOpen(BusinessClock.today(store.zone()), store.zone(), OffsetDateTime.now());
        change(ownerId, establishmentId, (hours, today) -> hours.withException(today, day, today));
        return OpenStoreTodayResponse.from(store);
    }

    private Establishment owned(UUID ownerId, UUID establishmentId) {
        return repository.findByIdAndOwnerId(establishmentId, ownerId)
                .orElseThrow(() -> new EstablishmentNotFoundException(establishmentId));
    }

    private BusinessHoursResponse change(UUID ownerId, UUID establishmentId, java.util.function.BiFunction<BusinessHours, LocalDate, BusinessHours> edit) {
        Establishment establishment = owned(ownerId, establishmentId);
        BusinessHours next = edit.apply(establishment.getBusinessHours(), BusinessClock.today(establishment.zone()));
        establishment.applyBusinessHours(next);
        repository.save(establishment);
        return BusinessHoursResponse.from(next, BusinessClock.today(establishment.zone()), establishment.getTimeZone());
    }
}
