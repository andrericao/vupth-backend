package com.ospaulos.vupth.domain.serviceItem.exception;

import java.util.UUID;

public class ServiceItemNotFoundException extends RuntimeException {
    public ServiceItemNotFoundException(UUID id) {
        super("Service item not found with id: " + id);
    }
    public ServiceItemNotFoundException() {
        super("No service items found");
    }

    /** O servico apagado (DEC-507) nao pode mais ser escolhido: para quem pede, e como se nao existisse. */
    public static void rejectRemoved(java.util.Collection<com.ospaulos.vupth.domain.serviceItem.model.ServiceItem> items) {
        items.stream().filter(com.ospaulos.vupth.domain.serviceItem.model.ServiceItem::isRemoved).findFirst().ifPresent(item -> {
            throw new ServiceItemNotFoundException(item.getId());
        });
    }
}
