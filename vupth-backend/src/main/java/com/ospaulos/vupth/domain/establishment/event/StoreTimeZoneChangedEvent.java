package com.ospaulos.vupth.domain.establishment.event;

import java.util.UUID;

/** O fuso da loja mudou com o endereco (DEC-575): a hora de fechar passou a ser outro instante. */
public record StoreTimeZoneChangedEvent(UUID establishmentId) {
}
