package com.ospaulos.vupth.domain.attendance.cut.service;

import com.ospaulos.vupth.domain.attendance.fitin.service.FitInRequestService;
import com.ospaulos.vupth.domain.serviceItem.event.ServiceItemRemovedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** apagar-servico-dali-para-frente (DEC-507): recusa as solicitacoes e os encaixes ainda pendentes com o servico apagado. */
@Component
@RequiredArgsConstructor
public class ServiceRemovedListener {

    private final CutRequestService cutRequestService;
    private final FitInRequestService fitInRequestService;

    @EventListener
    public void onRemoved(ServiceItemRemovedEvent event) {
        cutRequestService.refuseForRemovedService(event.serviceItemId());
        fitInRequestService.declineForRemovedService(event.professionalId(), event.serviceItemId());
    }
}
