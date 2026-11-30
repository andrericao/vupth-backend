package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.owner.repository.OwnerRepository;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * DEC-273 (cpf-prazo-e-trava): ligado o Asaas REAL, todo dia (a partir das 10h da loja) quem recebe dinheiro e ainda esta sem CPF
 * recebe um push. Antes do prazo: "informe ate dd/MM"; depois: "sua loja (ou o seu atendimento) esta travada". Uma pessoa, um aviso:
 * o dono que tambem e profissional recebe um so (a lista e por usuario). O dia do ultimo envio fica gravado, entao reiniciar o
 * servidor ou ter duas instancias nao manda duas vezes no mesmo dia.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpfReminderService {

    static final String LAST_DAY = "cpf.reminder.last_day";
    static final int SEND_HOUR = 10;

    private final PaymentGatewayService gateway;
    private final AppSettingService settings;
    private final ProfessionalRepository professionals;
    private final OwnerRepository owners;
    private final PushNotificationPublisher push;

    /** Envia o aviso do dia, se ainda nao foi. Devolve quantos receberam (0 quando nao era hora ou nao havia ninguem). */
    @Transactional
    public int remindIfDue(ZonedDateTime now) {
        var changesAt = gateway.changesAtIfConnected().orElse(null);
        if (changesAt == null || !"REAL".equals(gateway.mode())) {
            return 0; // sem o Asaas REAL ligado nao ha prazo nem trava
        }
        ZonedDateTime local = now.withZoneSameInstant(BusinessClock.zone());
        LocalDate today = local.toLocalDate();
        if (local.getHour() < SEND_HOUR || today.toString().equals(settings.text(LAST_DAY))) {
            return 0;
        }
        settings.setText(LAST_DAY, today.toString(), null);

        OffsetDateTime lockStarts = gateway.cpfLockStartsAt();
        boolean locked = lockStarts != null && !now.toOffsetDateTime().isBefore(lockStarts);
        String day = (lockStarts != null ? lockStarts : changesAt).atZoneSameInstant(BusinessClock.zone()).format(DateTimeFormatter.ofPattern("dd/MM"));
        String title = locked ? "Informe o seu CPF para voltar a atender" : "Informe o seu CPF até " + day;
        String body = locked
                ? "Sem o CPF, os clientes não conseguem entrar na sua fila nem agendar. Informe o CPF nas Configurações."
                : "Os pagamentos passam a ser recebidos pelo app em " + day
                        + ". Sem o CPF, a partir desse dia você não recebe clientes. Informe o CPF nas Configurações.";

        int sent = 0;
        for (BaseUser user : receiversWithoutCpf().values()) {
            try {
                push.notifyUser(user.getId(), title, body, Map.of("type", "CPF_REMINDER", "locked", locked,
                        "changesAt", changesAt.toString()));
                sent++;
            } catch (RuntimeException e) {
                log.warn("[CPF] aviso do dia nao enviado ao usuario {}: {}", user.getId(), e.toString());
            }
        }
        log.info("[CPF] aviso do dia {} enviado a {} usuarios sem CPF (trava {})", today, sent, locked ? "valendo" : "em " + day);
        return sent;
    }

    /** Donos e profissionais ativos sem CPF, um por pessoa. */
    Map<UUID, BaseUser> receiversWithoutCpf() {
        Map<UUID, BaseUser> byUser = new LinkedHashMap<>();
        for (Owner o : owners.findAll()) {
            add(byUser, o.getBaseUser());
        }
        for (Professional p : professionals.findAll()) {
            add(byUser, p.getBaseUser());
        }
        return byUser;
    }

    private static void add(Map<UUID, BaseUser> byUser, BaseUser user) {
        if (user != null && Boolean.TRUE.equals(user.getIsActive()) && !CpfLock.hasCpf(user)) {
            byUser.putIfAbsent(user.getId(), user);
        }
    }

    /** Para o teste: o "agora" com o relogio da loja. */
    public int remindIfDue() {
        return remindIfDue(OffsetDateTime.now().atZoneSameInstant(BusinessClock.zone()));
    }
}
