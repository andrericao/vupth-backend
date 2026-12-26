package com.ospaulos.vupth.domain.attendance.cut.service.impl;

import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** fuso-da-loja (DEC-519): a solicitacao perto da meia-noite, no dia e na hora da loja. */
class CutRequestStoreZoneTest {

    /** 23:30 do dia 24 em Sao Paulo; ja dia 25 em Noronha. */
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-25T02:30:00Z");

    @ParameterizedTest(name = "{0}")
    @DisplayName("o texto do aviso traz o dia e a hora da loja")
    @CsvSource({
            "America/Sao_Paulo,  24/12 as 23:30",
            "America/Manaus,     24/12 as 22:30",
            "America/Rio_Branco, 24/12 as 21:30",
            "America/Noronha,    25/12 as 00:30"})
    void noticeText(String zone, String expected) {
        assertThat(CutRequestServiceImpl.formatDay(NOW, ZoneId.of(zone))).isEqualTo(expected);
        assertThat(CutRequestServiceImpl.scheduleRequestPushBody("Ana", NOW, ZoneId.of(zone))).contains(expected);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("'assim que abrir' com o profissional em Fora vence as 23:59 do dia da loja")
    @CsvSource({
            "America/Sao_Paulo,  2026-12-25T02:59:00Z",
            "America/Manaus,     2026-12-25T03:59:00Z",
            "America/Rio_Branco, 2026-12-25T04:59:00Z",
            "America/Noronha,    2026-12-26T01:59:00Z"})
    void expiresAtTheEndOfTheStoreDay(String zone, String expected) {
        assertThat(CutRequestServiceImpl.expiresAtFor(null, NOW, ProfessionalStatus.OFF, ZoneId.of(zone)).toInstant())
                .isEqualTo(OffsetDateTime.parse(expected).toInstant());
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("um pedido para daqui a 1 h e 'outro dia' so onde a meia-noite cai no meio")
    @CsvSource({
            "America/Sao_Paulo,  true",
            "America/Manaus,     false",
            "America/Rio_Branco, false",
            "America/Noronha,    false"})
    void anotherDay(String zone, boolean expected) {
        assertThat(CutRequestServiceImpl.isForAnotherDay(NOW.plusHours(1), NOW, ZoneId.of(zone))).isEqualTo(expected);
    }
}
