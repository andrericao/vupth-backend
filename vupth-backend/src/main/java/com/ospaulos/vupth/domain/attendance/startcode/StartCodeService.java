package com.ospaulos.vupth.domain.attendance.startcode;

import com.ospaulos.vupth.api.websocket.dto.QueueNotification;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.exception.AttendanceNotFoundException;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.campaign.service.CouponCreditService;
import com.ospaulos.vupth.domain.establishment.exception.EstablishmentAccessDeniedException;
import com.ospaulos.vupth.domain.referral.service.ReferralCreditService;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.infrastructure.websocket.QueueWebSocketPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;

/**
 * codigo-de-inicio (DEC-303). O app do cliente pede o codigo do atendimento ({@link #codeFor}) e o guarda no aparelho; o
 * profissional o digita para iniciar. Sem celular ou bateria, "Iniciar sem codigo", sem motivo (DEC-441): o cliente e avisado e confirma
 * ou contesta; cupom, bonificacao e premio so valem com a confirmacao ({@link Attendance#benefitsOnHold()}).
 *
 * <p>Atendimento sem codigo (cliente sem o app, ou app antigo que nao pediu) inicia normal. Enquanto o Partner antigo estiver
 * nas lojas, o inicio sem corpo tambem passa ({@code vupth.start-code.required=false}); ligada, ele pede o codigo ou a escolha de iniciar sem ele.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StartCodeService {

    static final int MAX_ATTEMPTS = 5;
    static final int MAX_REASON = 300;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AttendanceRepository attendanceRepository;
    private final QueueWebSocketPublisher queuePublisher;
    private final PushNotificationPublisher pushPublisher;

    @Autowired(required = false)
    private CouponCreditService couponCreditService;

    @Autowired(required = false)
    private ReferralCreditService referralCreditService;

    @Value("${vupth.start-code.required:false}")
    private boolean required;

    /** A obrigatoriedade esta ligada? Desligada (DEC-375 e 378), o app nao mostra codigo e o agendado pode comecar antes da hora. */
    public boolean isRequired() {
        return required;
    }

    /** O codigo do atendimento do cliente; criado no primeiro pedido. 403 de outro cliente. */
    @Transactional
    public String codeFor(UUID attendanceId, UUID clientId) {
        Attendance a = load(attendanceId);
        if (a.getClient() == null || !a.getClient().getId().equals(clientId)) {
            throw new EstablishmentAccessDeniedException("Only the client of the attendance sees its start code.");
        }
        if (a.getStartCode() == null) {
            a.setStartCode(String.format("%03d", RANDOM.nextInt(1000)));
            attendanceRepository.save(a);
        }
        return a.getStartCode();
    }

    /**
     * Confere o codigo antes do inicio. Devolve {@code true} quando o profissional escolheu iniciar sem codigo:
     * {@code withoutCode} (DEC-441, sem motivo) ou o motivo do Partner antigo. Sem codigo e sem essa escolha, com a chave ligada, 422:
     * e assim que o app com a chave velha no cache descobre que precisa pedir o codigo. A tentativa errada
     * fica gravada mesmo com o 422.
     */
    @Transactional(noRollbackFor = StartCodeException.class)
    public boolean check(UUID attendanceId, String code, boolean withoutCode, String reason) {
        Attendance a = load(attendanceId);
        if (a.getStartCode() == null) {
            return false;
        }
        if (code != null && !code.isBlank()) {
            if (a.getStartCodeAttempts() >= MAX_ATTEMPTS) {
                throw new StartCodeException("START_CODE_LOCKED",
                        "Código errado muitas vezes. Use Iniciar sem código.");
            }
            if (code.trim().equals(a.getStartCode())) {
                return false;
            }
            a.setStartCodeAttempts(a.getStartCodeAttempts() + 1);
            attendanceRepository.save(a);
            int left = MAX_ATTEMPTS - a.getStartCodeAttempts();
            throw new StartCodeException(left > 0 ? "START_CODE_INVALID" : "START_CODE_LOCKED",
                    left > 0 ? "Código errado. Restam " + left + " tentativa(s)." : "Código errado muitas vezes. Use Iniciar sem código.");
        }
        if (withoutCode || reason != null && !reason.isBlank()) {
            return true;
        }
        if (required) {
            throw new StartCodeException("START_CODE_REQUIRED", "Informe o código do cliente ou inicie sem código.");
        }
        log.warn("[StartCode] inicio sem codigo e sem motivo (Partner antigo) — attendance={}", attendanceId);
        return false;
    }

    /** Depois do inicio sem codigo: guarda o motivo, se veio (Partner antigo), e pede a confirmacao ao cliente (WS e push). */
    @Transactional
    public void markStartedWithoutCode(UUID attendanceId, String reason) {
        Attendance a = load(attendanceId);
        a.setStartedWithoutCode(true);
        if (reason != null && !reason.isBlank()) {
            String r = reason.trim().replaceAll("\\s+", " ");
            a.setStartWithoutCodeReason(r.length() > MAX_REASON ? r.substring(0, MAX_REASON) : r);
        }
        attendanceRepository.save(a);
        if (a.getClient() == null) {
            return;
        }
        UUID clientId = a.getClient().getId();
        UUID shopId = a.getEstablishment() == null ? null : a.getEstablishment().getId();
        String message = "Seu atendimento começou sem o código. Foi você? Confirme para valerem cupom e prêmio.";
        queuePublisher.notifyClient(clientId, QueueNotification.of("START_WITHOUT_CODE", attendanceId, shopId, message));
        pushPublisher.notifyUser(clientId, "Atendimento iniciado sem código", message,
                Map.of("type", "START_WITHOUT_CODE", "attendanceId", String.valueOf(attendanceId)));
    }

    /** A resposta do cliente ao inicio sem codigo: confirma (libera os beneficios) ou contesta. Uma vez so. */
    @Transactional
    public void confirm(UUID attendanceId, UUID clientId, boolean confirmed) {
        Attendance a = load(attendanceId);
        if (a.getClient() == null || !a.getClient().getId().equals(clientId)) {
            throw new EstablishmentAccessDeniedException("Only the client of the attendance answers the start without code.");
        }
        if (!a.isStartedWithoutCode() || a.getStartClientConfirmed() != null) {
            throw new StartCodeException("START_CONFIRMATION_NOT_PENDING", "Não há início sem código para responder.");
        }
        a.setStartClientConfirmed(confirmed);
        attendanceRepository.save(a);
        log.info("[StartCode] cliente {} o inicio sem codigo — attendance={}", confirmed ? "confirmou" : "contestou", attendanceId);
        if (a.getProfessional() != null) {
            queuePublisher.notifyClient(a.getProfessional().getId(), QueueNotification.of(
                    confirmed ? "START_CONFIRMED" : "START_CONTESTED", attendanceId,
                    a.getEstablishment() == null ? null : a.getEstablishment().getId(),
                    confirmed ? "O cliente confirmou o início sem código." : "O cliente contestou o início sem código."));
        }
        if (confirmed && a.getStatus() == AttendanceStatus.FINISHED) {
            afterCommit(() -> {
                if (couponCreditService != null) {
                    couponCreditService.credit(attendanceId);
                }
                if (referralCreditService != null) {
                    referralCreditService.credit(attendanceId);
                }
            });
        }
    }

    private static void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    task.run();
                } catch (Exception e) {
                    log.error("[StartCode] credito depois da confirmacao falhou: {}", e.getMessage(), e);
                }
            }
        });
    }

    private Attendance load(UUID attendanceId) {
        return attendanceRepository.findById(attendanceId).orElseThrow(() -> new AttendanceNotFoundException(attendanceId));
    }
}
