package com.ospaulos.vupth.unit.terms;

import com.ospaulos.vupth.domain.terms.service.TermsNoticeScheduler;
import com.ospaulos.vupth.domain.terms.service.TermsNoticeSender;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TermsNoticeSenderTest {

    @Test
    @DisplayName("exigida igual a de base: ninguem precisa ler, nada consulta nem envia")
    void baselineSendsNothing() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        EmailSender email = mock(EmailSender.class);
        var sender = new TermsNoticeSender(jdbc, email, "2026-11-15", " 2026-11-15 ", 200);

        assertThat(sender.sendDue(ZonedDateTime.now())).isZero();
        verifyNoInteractions(jdbc, email);
    }

    @Test
    @DisplayName("o ciclo do agendador chama o envio e nunca lanca (o timer nao pode morrer)")
    void schedulerCycleNeverThrows() throws Exception {
        TermsNoticeSender sender = mock(TermsNoticeSender.class);
        doThrow(new RuntimeException("banco fora")).when(sender).sendDue();
        var scheduler = new TermsNoticeScheduler(sender);
        var m = TermsNoticeScheduler.class.getDeclaredMethod("runCycle");
        m.setAccessible(true);

        m.invoke(scheduler);
        verify(sender).sendDue();
    }
}
