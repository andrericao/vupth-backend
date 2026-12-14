package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.attendance.service.AttendanceService;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * DEC-273 (cpf-prazo-e-trava, corrigida em 30/11; prazo por pessoa na DEC-327): com o Asaas REAL ligado, todo dia de manha (a partir das 7h da loja) os agendados
 * (INTENTION) do dia com a loja do dono sem CPF ou com o profissional sem CPF recebem o aviso de loja (ou profissional) indisponivel
 * e sao cancelados <b>sem multa</b> (senao a promocao os poria numa fila que ninguem atende). A fila viva nao e mexida: quem ja
 * esta nela e atendido e ninguem novo entra (o {@link CpfLock} recusa). Uma vez por dia (o dia gravado em {@link #SWEPT_DAY}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpfLockSweep {

    static final String SWEPT_DAY = "cpf.lock.swept_day";
    static final int MORNING_HOUR = 7;
    public static final String PUSH_TYPE = "ENTRY_CANCELLED_UNAVAILABLE";
    public static final String STORE_UNAVAILABLE = "STORE_UNAVAILABLE";
    public static final String PROFESSIONAL_UNAVAILABLE = "PROFESSIONAL_UNAVAILABLE";

    private final CpfLock cpfLock;
    private final AppSettingService settings;
    private final AttendanceRepository attendances;
    private final AttendanceService attendanceService;
    private final PushNotificationPublisher push;

    public int sweepIfDue() {
        return sweepIfDue(java.time.ZonedDateTime.now(BusinessClock.zone()));
    }

    /** Devolve quantos agendados do dia foram avisados e cancelados (0 se a trava nao vale, antes das 7h ou se o dia ja foi). */
    @Transactional
    public int sweepIfDue(java.time.ZonedDateTime now) {
        java.time.ZonedDateTime local = now.withZoneSameInstant(BusinessClock.zone());
        java.time.LocalDate today = local.toLocalDate();
        if (!cpfLock.active() || local.getHour() < MORNING_HOUR || today.toString().equals(settings.text(SWEPT_DAY))) {
            return 0;
        }
        settings.setText(SWEPT_DAY, today.toString(), null);
        OffsetDateTime dayEnd = today.plusDays(1).atStartOfDay(BusinessClock.zone()).toOffsetDateTime();
        int cancelled = 0;
        for (Attendance a : attendances.findIntentionsFrom(today.atStartOfDay(BusinessClock.zone()).toOffsetDateTime())) {
            if (a.getDesiredTime() != null && !a.getDesiredTime().isBefore(dayEnd)) {
                break; // ordenados pelo horario: o resto e de outro dia (avisado na manha dele)
            }
            // DEC-327: o prazo e de cada pessoa (leitura dos termos + 7 dias)
            String reason = cpfLock.storeLocked(a.getEstablishment()) ? STORE_UNAVAILABLE
                    : cpfLock.professionalLocked(a.getProfessional()) ? PROFESSIONAL_UNAVAILABLE
                    : null;
            if (reason == null) {
                continue;
            }
            attendanceService.cancelIntentionWithoutFine(a);
            cancelled++;
            notifyClient(a, reason);
        }
        log.info("[CPF] trava, manha de {}: {} agendados do dia avisados e cancelados sem multa", today, cancelled);
        return cancelled;
    }

    private void notifyClient(Attendance a, String reason) {
        if (a.getClient() == null) {
            return;
        }
        String title = STORE_UNAVAILABLE.equals(reason) ? "Loja indisponível" : "Profissional indisponível";
        String who = STORE_UNAVAILABLE.equals(reason)
                ? "A loja " + a.getEstablishment().getName() + " está indisponível hoje."
                : "O profissional que você agendou está indisponível hoje.";
        try {
            push.notifyUser(a.getClient().getId(), title, who + " Seu agendamento foi cancelado, sem multa.",
                    Map.of("type", PUSH_TYPE, "reason", reason, "attendanceId", a.getId().toString(),
                            "establishmentId", a.getEstablishment().getId().toString()));
        } catch (RuntimeException e) {
            log.warn("[CPF] aviso do cancelamento nao enviado ao cliente do atendimento {}: {}", a.getId(), e.toString());
        }
    }
}
