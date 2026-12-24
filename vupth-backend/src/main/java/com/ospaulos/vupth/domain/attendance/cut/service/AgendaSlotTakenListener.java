package com.ospaulos.vupth.domain.attendance.cut.service;

import com.ospaulos.vupth.domain.attendance.event.AgendaSlotTakenEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** horario-ocupado-avisa-o-cliente (DEC-515): encerra e avisa quem ainda esperava resposta para o horario que acabou de ser ocupado. */
@Component
@RequiredArgsConstructor
public class AgendaSlotTakenListener {

    private final CutRequestService cutRequestService;

    @EventListener
    public void onTaken(AgendaSlotTakenEvent event) {
        cutRequestService.closeForTakenSlot(event.professionalId(), event.clientId(), event.start(), event.minutes());
    }
}
