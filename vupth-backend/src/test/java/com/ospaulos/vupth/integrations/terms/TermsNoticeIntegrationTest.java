package com.ospaulos.vupth.integrations.terms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.terms.service.TermsNoticeSender;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * email-dos-termos (DEC-354): com a versao exigida nova, quem nao leu recebe o e-mail aprovado uma vez por versao, ate o teto do dia
 * (aqui 2, no lugar dos 200); quem leu, a conta inativa e quem ja recebeu ficam de fora. As outras contas do banco de teste sao
 * marcadas como avisadas ontem, para so as deste teste contarem.
 */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"vupth.terms.required-version=2099-01-01", "vupth.terms.baseline-version=2026-11-15",
        "vupth.terms.notice-daily-cap=2"})
class TermsNoticeIntegrationTest {

    private static final String VERSION = "2099-01-01";
    private static final String BODY = "Atualizamos os Termos de Uso e a Política de Privacidade. "
            + "Para continuar usando o VUPTH, abra o app e leia a versão nova.";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired TermsNoticeSender sender;
    @MockBean EmailSender email;

    private final Faker faker = new Faker();

    private TestUserUtils.UserAuthAndToken unread() throws Exception {
        var u = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        jdbc.update("DELETE FROM user_terms_reading WHERE user_id = ?", UUID.fromString(u.id()));
        return u;
    }

    private void othersAlreadyNotified(ZonedDateTime now, List<String> mine) {
        jdbc.update("DELETE FROM user_terms_notice WHERE version = ?", VERSION);
        jdbc.query("SELECT id FROM base_user", rs -> {
            UUID id = rs.getObject("id", UUID.class);
            if (!mine.contains(id.toString())) {
                jdbc.update("INSERT INTO user_terms_notice (user_id, version, notified_at) VALUES (?, ?, ?)",
                        id, VERSION, java.sql.Timestamp.from(now.minusDays(2).toInstant()));
            }
        });
    }

    @Test
    @DisplayName("uma vez por versao, so para quem nao leu e esta ativo; teto do dia; o resto sai no dia seguinte")
    void oncePerVersionWithDailyCap() throws Exception {
        ZonedDateTime now = ZonedDateTime.of(2099, 1, 2, 10, 0, 0, 0, BusinessClock.zone());
        var a = unread();
        var b = unread();
        var c = unread();
        var read = TestUserUtils.registerAndLoginUser(mvc, mapper, faker); // nasce com a versao exigida lida
        var inactive = unread();
        jdbc.update("UPDATE base_user SET is_active = FALSE WHERE id = ?", UUID.fromString(inactive.id()));
        othersAlreadyNotified(now, List.of(a.id(), b.id(), c.id(), read.id(), inactive.id()));

        assertThat(sender.sendDue(now)).isEqualTo(2);
        assertThat(sender.sendDue(now.plusHours(1))).isZero(); // teto do dia cheio
        assertThat(sender.sendDue(now.plusDays(1))).isEqualTo(1);
        assertThat(sender.sendDue(now.plusDays(2))).isZero(); // todos ja receberam

        for (var u : List.of(a, b, c)) {
            verify(email, times(1)).send(eq(u.email()), eq("[VUPTH] Atualizamos os Termos de Uso e a Política de Privacidade"), eq(BODY));
        }
        verify(email, never()).send(eq(read.email()), anyString(), anyString());
        verify(email, never()).send(eq(inactive.email()), anyString(), anyString());
    }

    @Test
    @DisplayName("falha no envio: a linha nao fica gravada e o e-mail sai no proximo ciclo")
    void failureRetriesNextCycle() throws Exception {
        ZonedDateTime now = ZonedDateTime.of(2099, 2, 1, 10, 0, 0, 0, BusinessClock.zone());
        var a = unread();
        othersAlreadyNotified(now, List.of(a.id()));
        doThrow(new RuntimeException("smtp fora")).when(email).send(eq(a.email()), anyString(), anyString());

        assertThat(sender.sendDue(now)).isZero();
        Integer rows = jdbc.queryForObject("SELECT count(*) FROM user_terms_notice WHERE user_id = ? AND version = ?",
                Integer.class, UUID.fromString(a.id()), VERSION);
        assertThat(rows).isZero();

        org.mockito.Mockito.reset(email);
        clearInvocations(email);
        assertThat(sender.sendDue(now.plusHours(1))).isEqualTo(1);
        verify(email, times(1)).send(eq(a.email()), anyString(), anyString());
    }
}
