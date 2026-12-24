package com.ospaulos.vupth.domain.attendance.cut.service;

import com.ospaulos.vupth.domain.attendance.event.AgendaSlotTakenEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** horario-ocupado-avisa-o-cliente (DEC-515): ajusta, ou encerra com aviso, o pedido pendente do horario que acabou de ser ocupado. */
@Component
@RequiredArgsConstructor
public class AgendaSlotTakenListener {

    private final CutRequestService cutRequestService;
    private final CutRequestExpiryScheduler expiryScheduler;

    @EventListener
    public void onTaken(AgendaSlotTakenEvent event) {
        cutRequestService.closeForTakenSlot(event.professionalId(), event.clientId(), event.start(), event.minutes());
    }

    /** Pedido que andou para mais cedo vence mais cedo: o despertador volta a olhar a cabeca. */
    @TransactionalEventListener
    public void afterTaken(AgendaSlotTakenEvent event) {
        expiryScheduler.reschedule();
    }
}
