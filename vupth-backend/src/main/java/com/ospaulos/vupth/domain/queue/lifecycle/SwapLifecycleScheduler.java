package com.ospaulos.vupth.domain.queue.lifecycle;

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
import java.time.OffsetDateTime;

/**
 * ciclo-do-pedido-de-troca (DEC-282): a cada minuto, encerra os pedidos de troca que deixaram de valer e
 * nao tiveram evento proprio: a previsao de quem pediu chegou a zero, o pedido de fora da fila passou do
 * dia, e a rede de seguranca para saidas da fila por caminhos que nao chamam o gancho. No teste fica desligado ({@code vupth.swap-lifecycle.auto-arm=false});
 * os testes chamam {@link SwapLifecycleService#sweep} direto.
 */
@Slf4j
@Component
public class SwapLifecycleScheduler {

    static final Duration PERIOD = Duration.ofMinutes(1);

    private final SwapLifecycleService lifecycleService;

    @Value("${vupth.swap-lifecycle.auto-arm:true}")
    private boolean autoArm = true;

    @Autowired(required = false)
    private ClusterLock clusterLock;

    private ThreadPoolTaskScheduler taskScheduler;

    public SwapLifecycleScheduler(SwapLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostConstruct
    void init() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("swap-lifecycle-");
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
            log.info("[SwapLifecycle] varredura — auto-arm desligado (profile de teste)");
            return;
        }
        taskScheduler.scheduleAtFixedRate(this::runCycle, PERIOD);
        log.info("[SwapLifecycle] varredura armada a cada {}", PERIOD);
    }

    /** Um ciclo, com a trava entre instancias. Nunca lanca: o timer nao pode morrer. */
    void runCycle() {
        try {
            if (clusterLock == null) {
                lifecycleService.sweep(OffsetDateTime.now());
            } else {
                clusterLock.runExclusive("swap-lifecycle", () -> lifecycleService.sweep(OffsetDateTime.now()));
            }
        } catch (Exception e) {
            log.warn("[SwapLifecycle] varredura — falha no ciclo: {}", e.getMessage());
        }
    }
}
