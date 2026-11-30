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
 * DEC-273: de hora em hora, o aviso da manha aos agendados do dia nas lojas e profissionais travados ({@link CpfLockSweep}). Mesmo molde do
 * {@code DataRetentionScheduler}: timer proprio e a trava entre instancias do {@link ClusterLock}.
 */
@Slf4j
@Component
public class CpfLockScheduler {

    static final Duration PERIOD = Duration.ofHours(1);

    private final CpfLockSweep sweep;

    @Value("${vupth.cpf-lock.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    private ThreadPoolTaskScheduler taskScheduler;

    public CpfLockScheduler(CpfLockSweep sweep) {
        this.sweep = sweep;
    }

    private void cycle() {
        sweep.sweepIfDue();
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("cpf-lock-");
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
            log.info("[CPF] trava — auto-arm desligado (profile de teste)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[CPF] trava — ciclo armado a cada {}", PERIOD);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                cycle();
            } else {
                clusterLock.runExclusive("cpf-lock", this::cycle);
            }
        } catch (Exception e) {
            log.warn("[CPF] trava — falha no ciclo: {}", e.getMessage());
        }
    }
}
