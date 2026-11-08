package com.ospaulos.vupth.domain.queue.vacancy.model;

/** DEC-191: OPEN (oferecida), FILLED (alguem levou), CLOSED (o tempo que sobra nao cabe nem o servico mais curto, ou a origem saiu). */
public enum VacancyStatus {
    OPEN, FILLED, CLOSED
}
