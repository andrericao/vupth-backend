package com.ospaulos.vupth.domain.retention.service;

import com.ospaulos.vupth.infrastructure.config.ClusterLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Unit tests — o ciclo diario dos prazos de retencao LGPD (retencao-lgpd-apagar-por-prazo). */
class DataRetentionSchedulerTest {

    @Test
    @DisplayName("runCycle: sem trava, direto; com trava, por ela; erro e engolido")
    void runCycle() {
        DataRetentionService service = mock(DataRetentionService.class);
        DataRetentionScheduler scheduler = new DataRetentionScheduler(service);

        scheduler.runCycle();
        verify(service).applyRetention();

        ClusterLock lock = mock(ClusterLock.class);
        when(lock.runExclusive(eq("data-retention"), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(1).run();
            return true;
        });
        ReflectionTestUtils.setField(scheduler, "clusterLock", lock);
        scheduler.runCycle();
        verify(service, times(2)).applyRetention();

        when(lock.runExclusive(anyString(), any())).thenThrow(new RuntimeException("trava fora"));
        assertThatCode(scheduler::runCycle).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("onBoot arma (ou nao, com auto-arm desligado); shutdown sem init nao quebra")
    void lifecycle() {
        DataRetentionScheduler scheduler = new DataRetentionScheduler(mock(DataRetentionService.class));
        assertThatCode(scheduler::shutdown).doesNotThrowAnyException();

        scheduler.init();
        ReflectionTestUtils.setField(scheduler, "autoArm", false);
        assertThatCode(scheduler::onBoot).doesNotThrowAnyException();
        ReflectionTestUtils.setField(scheduler, "autoArm", true);
        assertThatCode(scheduler::onBoot).doesNotThrowAnyException();
        scheduler.shutdown();
    }
}
