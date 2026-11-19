package com.ospaulos.vupth.domain.retention.service;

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
 * Aplica, uma vez por dia (e no boot), os prazos de retencao LGPD ({@link DataRetentionService}): Auditoria com mais de 6
 * meses e atendimento com mais de 7 anos. Mesmo molde do {@code SupportRetentionScheduler}: timer proprio e a trava
 * entre instancias do {@link ClusterLock}.
 */
@Slf4j
@Component
public class DataRetentionScheduler {

    static final Duration PERIOD = Duration.ofDays(1);

    private final DataRetentionService retentionService;

    @Value("${vupth.data-retention.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    @Autowired(required = false)
    private com.ospaulos.vupth.infrastructure.sentry.SentryCron sentryCron;

    private ThreadPoolTaskScheduler taskScheduler;

    public DataRetentionScheduler(DataRetentionService retentionService) {
        this.retentionService = retentionService;
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("data-retention-");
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
            log.info("[Retencao] prazos — auto-arm desligado (profile de teste)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[Retencao] prazos — ciclo armado a cada {}", PERIOD);
    }

    /** sentry-monitor-de-cron: o ciclo diario manda check-in (se o monitor estiver ligado em vupth.sentry.cron-monitors). */
    private void monitored() {
        if (sentryCron == null) {
            retentionService.applyRetention();
            return;
        }
        sentryCron.run("data-retention", io.sentry.MonitorSchedule.interval(1, io.sentry.MonitorScheduleUnit.DAY), "UTC",
                120, 30, retentionService::applyRetention);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                monitored();
            } else {
                clusterLock.runExclusive("data-retention", this::monitored);
            }
        } catch (Exception e) {
            log.warn("[Retencao] prazos — falha no ciclo: {}", e.getMessage());
        }
    }
}
