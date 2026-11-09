package com.ospaulos.vupth.domain.queue.vacancy.model;

/** DEC-191: ACTIVE ate o fim do expediente; FULFILLED ao aceitar uma vaga; CANCELLED pelo cliente ou por outro do mesmo tipo. */
public enum VacancyWatchStatus {
    ACTIVE, FULFILLED, CANCELLED
}
