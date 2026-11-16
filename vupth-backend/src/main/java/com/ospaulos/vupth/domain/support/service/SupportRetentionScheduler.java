package com.ospaulos.vupth.domain.support.service;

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
 * Aplica, uma vez por dia (e no boot), os prazos LGPD do Suporte ({@link SupportRetentionService}): mensagem com mais de 12
 * meses e voto com mais de 90 dias. Mesmo molde do {@code AccessLogPurgeScheduler}: timer proprio, sem
 * {@code @EnableScheduling}, e a trava entre instancias do {@link ClusterLock}.
 */
@Slf4j
@Component
public class SupportRetentionScheduler {

    static final Duration PERIOD = Duration.ofDays(1);

    private final SupportRetentionService retentionService;

    @Value("${vupth.support-retention.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    @Autowired(required = false)
    private com.ospaulos.vupth.infrastructure.sentry.SentryCron sentryCron;

    private ThreadPoolTaskScheduler taskScheduler;

    public SupportRetentionScheduler(SupportRetentionService retentionService) {
        this.retentionService = retentionService;
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("support-retention-");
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
            log.info("[Suporte] prazos — auto-arm desligado (profile de teste)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[Suporte] prazos — ciclo armado a cada {}", PERIOD);
    }

    /** sentry-monitor-de-cron: o ciclo diario manda check-in (se o monitor estiver ligado em vupth.sentry.cron-monitors). */
    private void monitored() {
        if (sentryCron == null) {
            retentionService.purgeExpired();
            return;
        }
        sentryCron.run("support-retention", io.sentry.MonitorSchedule.interval(1, io.sentry.MonitorScheduleUnit.DAY), "UTC",
                120, 30, retentionService::purgeExpired);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                monitored();
            } else {
                clusterLock.runExclusive("support-retention", this::monitored);
            }
        } catch (Exception e) {
            log.warn("[Suporte] prazos — falha no ciclo: {}", e.getMessage());
        }
    }
}
