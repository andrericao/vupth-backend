package com.ospaulos.vupth.domain.serviceItem.event;

import java.util.UUID;

/** O servico foi apagado dali para a frente (DEC-507). Ouvido na mesma transacao: os pedidos pendentes com ele sao recusados. */
public record ServiceItemRemovedEvent(UUID serviceItemId, UUID professionalId) {
}
