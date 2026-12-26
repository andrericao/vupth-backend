package com.ospaulos.vupth.domain.pricepolicy.service;

import com.ospaulos.vupth.infrastructure.config.ClusterLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Unit tests — o disparo da tarefa de tempo: precos novos que passam a valer no dia. */
class PriceChangeSchedulerTest {

    private final PricePolicyService service = mock(PricePolicyService.class);
    private final ThreadPoolTaskScheduler timer = mock(ThreadPoolTaskScheduler.class);
    private final PriceChangeScheduler scheduler = new PriceChangeScheduler(service);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(scheduler, "taskScheduler", timer);
    }

    @Test
    @DisplayName("ao subir, arma o ciclo no periodo certo, e cada disparo chama o servico")
    void armsOnBoot() {
        armed().run();

        verify(service).applyDue();
    }

    @Test
    @DisplayName("um ciclo que falha nao mata o timer: o disparo seguinte trabalha")
    void survivesAFailedCycle() {
        when(service.applyDue()).thenThrow(new RuntimeException("banco fora")).thenReturn(1);
        Runnable cycle = armed();

        assertThatCode(cycle::run).doesNotThrowAnyException();
        cycle.run();

        verify(service, times(2)).applyDue();
    }

    @Test
    @DisplayName("com outra instancia na trava, nao trabalha; trava livre, trabalha; trava com erro, segue vivo")
    void runsUnderTheClusterLock() {
        ClusterLock lock = mock(ClusterLock.class);
        ReflectionTestUtils.setField(scheduler, "clusterLock", lock);
        Runnable cycle = armed();

        when(lock.runExclusive(eq("price-change"), any())).thenReturn(false);
        cycle.run();
        verifyNoInteractions(service);

        when(lock.runExclusive(eq("price-change"), any())).thenThrow(new RuntimeException("trava fora"));
        assertThatCode(cycle::run).doesNotThrowAnyException();
        verifyNoInteractions(service);

        doAnswer(inv -> {
            inv.<Runnable>getArgument(1).run();
            return true;
        }).when(lock).runExclusive(eq("price-change"), any());
        cycle.run();
        verify(service).applyDue();
    }

    @Test
    @DisplayName("auto-arm desligado nao arma nada; desligar o servidor para o timer")
    void autoArmOffAndShutdown() {
        ReflectionTestUtils.setField(scheduler, "autoArm", false);
        scheduler.onBoot();
        verifyNoInteractions(timer);

        scheduler.shutdown();
        verify(timer).shutdown();
    }

    /** Sobe o servidor e devolve o que ficou armado no timer. */
    private Runnable armed() {
        scheduler.onBoot();
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        ArgumentCaptor<Duration> period = ArgumentCaptor.forClass(Duration.class);
        verify(timer).scheduleAtFixedRate(task.capture(), period.capture());
        assertThat(period.getValue()).isEqualTo(Duration.ofHours(1));
        return task.getValue();
    }
}
