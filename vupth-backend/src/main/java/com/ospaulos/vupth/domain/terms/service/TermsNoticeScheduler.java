package com.ospaulos.vupth.domain.terms.service;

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
 * email-dos-termos (DEC-354): <b>desligado por padrao desde a DEC-362</b> (termos viram pendencia, sem e-mail); so arma com
 * {@code vupth.terms-notice.auto-arm=true}. De hora em hora, o e-mail de termos novos ({@link TermsNoticeSender}), ate 200 por dia. Mesmo molde do
 * {@code CpfLockScheduler}: timer proprio e a trava entre instancias do {@link ClusterLock}.
 */
@Slf4j
@Component
public class TermsNoticeScheduler {

    static final Duration PERIOD = Duration.ofHours(1);

    private final TermsNoticeSender sender;

    @Value("${vupth.terms-notice.auto-arm:false}")
    private boolean autoArm = false;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    private ThreadPoolTaskScheduler taskScheduler;

    public TermsNoticeScheduler(TermsNoticeSender sender) {
        this.sender = sender;
    }

    private void cycle() {
        sender.sendDue();
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("terms-notice-");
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
            log.info("[Termos] e-mail — desligado (DEC-362)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[Termos] e-mail — ciclo armado a cada {}", PERIOD);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                cycle();
            } else {
                clusterLock.runExclusive("terms-notice", this::cycle);
            }
        } catch (Exception e) {
            log.warn("[Termos] e-mail — falha no ciclo: {}", e.getMessage());
        }
    }
}
