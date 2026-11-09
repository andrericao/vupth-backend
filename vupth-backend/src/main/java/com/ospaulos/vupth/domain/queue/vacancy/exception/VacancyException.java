package com.ospaulos.vupth.domain.queue.vacancy.exception;

import org.springframework.http.HttpStatus;

/**
 * Recusas da vaga (DEC-191): 404 {@code VACANCY_NOT_FOUND} (tambem para quem nao recebeu a oferta), 409 {@code VACANCY_FILLED} (outro
 * levou ou a vaga fechou), 409 {@code VACANCY_TIME_CONFLICT} (o cliente ja tem atendimento nesse horario), 422 {@code VACANCY_DOES_NOT_FIT}
 * (o servico nao cabe no tempo livre) e 422 {@code VACANCY_INVALID}.
 */
public class VacancyException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private VacancyException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }

    public String getCode() { return code; }

    public static VacancyException notFound() {
        return new VacancyException(HttpStatus.NOT_FOUND, "VACANCY_NOT_FOUND", "Vaga não encontrada.");
    }

    public static VacancyException filled() {
        return new VacancyException(HttpStatus.CONFLICT, "VACANCY_FILLED", "Vaga preenchida.");
    }

    public static VacancyException timeConflict() {
        return new VacancyException(HttpStatus.CONFLICT, "VACANCY_TIME_CONFLICT", "Você já tem um atendimento nesse horário.");
    }

    public static VacancyException doesNotFit() {
        return new VacancyException(HttpStatus.UNPROCESSABLE_ENTITY, "VACANCY_DOES_NOT_FIT", "O seu serviço não cabe nessa vaga.");
    }

    public static VacancyException invalid(String message) {
        return new VacancyException(HttpStatus.UNPROCESSABLE_ENTITY, "VACANCY_INVALID", message);
    }
}
