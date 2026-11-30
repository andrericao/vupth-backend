package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * DEC-273 (cpf-prazo-e-trava), na hora da trava (meia-noite do dia X): os agendados (INTENTION) do dia X em diante com a loja do
 * dono sem CPF ou com o profissional sem CPF sao cancelados <b>sem multa</b> e o cliente recebe o push. A fila viva nao e mexida:
 * quem ja esta nela e atendido, ninguem novo entra (o {@link CpfLock} recusa) e a loja nao reabre. Roda uma vez por virada (o dia
 * gravado em {@link #SWEPT_FOR}); desligar e religar o Asaas abre outra virada, e outra varredura.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpfLockSweep {

    static final String SWEPT_FOR = "cpf.lock.swept_for";
    public static final String PUSH_TYPE = "ENTRY_CANCELLED_UNAVAILABLE";
    public static final String STORE_UNAVAILABLE = "STORE_UNAVAILABLE";
    public static final String PROFESSIONAL_UNAVAILABLE = "PROFESSIONAL_UNAVAILABLE";

    private final PaymentGatewayService gateway;
    private final AppSettingService settings;
    private final AttendanceRepository attendances;
    private final AttendanceService attendanceService;
    private final PushNotificationPublisher push;

    /** Devolve quantos agendados foram cancelados (0 se a trava nao vale ou se esta virada ja foi varrida). */
    @Transactional
    public int sweepIfDue() {
        OffsetDateTime starts = gateway.cpfLockStartsAt();
        if (starts == null || !gateway.cpfRequired() || starts.toString().equals(settings.text(SWEPT_FOR))) {
            return 0;
        }
        settings.setText(SWEPT_FOR, starts.toString(), null);
        int cancelled = 0;
        for (Attendance a : attendances.findIntentionsFrom(starts)) {
            String reason = a.getEstablishment() != null && CpfLock.ownerWithoutCpf(a.getEstablishment()) ? STORE_UNAVAILABLE
                    : a.getProfessional() != null && !CpfLock.hasCpf(a.getProfessional().getBaseUser()) ? PROFESSIONAL_UNAVAILABLE
                    : null;
            if (reason == null) {
                continue;
            }
            attendanceService.cancelIntentionWithoutFine(a);
            cancelled++;
            notifyClient(a, reason);
        }
        log.info("[CPF] trava de {}: {} agendados cancelados sem multa", starts, cancelled);
        return cancelled;
    }

    private void notifyClient(Attendance a, String reason) {
        if (a.getClient() == null) {
            return;
        }
        String title = STORE_UNAVAILABLE.equals(reason) ? "Loja indisponível" : "Profissional indisponível";
        String who = STORE_UNAVAILABLE.equals(reason)
                ? "A loja " + a.getEstablishment().getName() + " ficou indisponível."
                : "O profissional que você agendou ficou indisponível.";
        try {
            push.notifyUser(a.getClient().getId(), title, who + " Seu agendamento foi cancelado, sem multa.",
                    Map.of("type", PUSH_TYPE, "reason", reason, "attendanceId", a.getId().toString(),
                            "establishmentId", a.getEstablishment().getId().toString()));
        } catch (RuntimeException e) {
            log.warn("[CPF] aviso do cancelamento nao enviado ao cliente do atendimento {}: {}", a.getId(), e.toString());
        }
    }
}
