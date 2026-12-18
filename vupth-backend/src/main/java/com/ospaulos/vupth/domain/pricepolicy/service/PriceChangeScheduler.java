package com.ospaulos.vupth.domain.pricepolicy.service;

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
 * aviso-de-preco-7-dias (DEC-414): de hora em hora, e ao subir, poe em vigor os precos cuja data X chegou. Se a instancia dormiu
 * (Render), o primeiro ciclo depois de acordar recupera o atraso. Mesmo molde do {@code CpfLockScheduler}.
 */
@Slf4j
@Component
public class PriceChangeScheduler {

    static final Duration PERIOD = Duration.ofHours(1);

    private final PricePolicyService service;

    @Value("${vupth.price-change.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    private ThreadPoolTaskScheduler taskScheduler;

    public PriceChangeScheduler(PricePolicyService service) {
        this.service = service;
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("price-change-");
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
        if (autoArm) {
            taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        }
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                service.applyDue();
            } else {
                clusterLock.runExclusive("price-change", service::applyDue);
            }
        } catch (Exception e) {
            log.warn("[PricePolicy] falha ao aplicar os precos do dia: {}", e.getMessage());
        }
    }
}
