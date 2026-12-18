package com.ospaulos.vupth.domain.payment;

import java.util.UUID;

/** A conta de recebimento do profissional ficou ativa (DEC-413): comeca o prazo do aviso de preco (DEC-414). */
public record PaymentAccountActivatedEvent(UUID professionalId) {
}
