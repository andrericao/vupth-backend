package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.infrastructure.config.ClusterLock;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * DEC-273: confere de hora em hora se o aviso do CPF do dia ja saiu ({@link CpfReminderService}). Mesmo molde do
 * {@code DataRetentionScheduler}: timer proprio e a trava entre instancias do {@link ClusterLock}.
 */
@Slf4j
@Component
public class CpfReminderScheduler {

    static final Duration PERIOD = Duration.ofHours(1);

    private final CpfReminderService reminders;

    @Value("${vupth.cpf-reminder.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    private ThreadPoolTaskScheduler taskScheduler;

    public CpfReminderScheduler(CpfReminderService reminders) {
        this.reminders = reminders;
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("cpf-reminder-");
        scheduler.setDaemon(true);
        scheduler.initialize();
        this.taskScheduler = scheduler;
    }

    @PreDestroy
    void shutdown() {
        if (taskScheduler != null) {
            taskScheduler.shutdown();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onBoot() {
        if (!autoArm) {
            log.info("[CPF] aviso do dia — auto-arm desligado (profile de teste)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[CPF] aviso do dia — ciclo armado a cada {}", PERIOD);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                reminders.remindIfDue();
            } else {
                clusterLock.runExclusive("cpf-reminder", reminders::remindIfDue);
            }
        } catch (Exception e) {
            log.warn("[CPF] aviso do dia — falha no ciclo: {}", e.getMessage());
        }
    }
}
