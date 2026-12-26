package com.ospaulos.vupth.unit.timezone;

import com.ospaulos.vupth.domain.establishment.valueObject.StoreZones;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** fuso-da-loja (DEC-575): o fuso e o do lugar, tambem em Fernando de Noronha e no oeste do Amazonas. */
class StoreZonesTest {

    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @ParameterizedTest(name = "{0}: UTC{1}")
    @DisplayName("os 27 estados: a diferenca para o UTC")
    @CsvSource({"SP,-3", "RJ,-3", "MG,-3", "ES,-3", "PR,-3", "SC,-3", "RS,-3", "GO,-3", "DF,-3", "BA,-3", "SE,-3", "AL,-3", "PE,-3", "PB,-3",
            "RN,-3", "CE,-3", "PI,-3", "MA,-3", "PA,-3", "AP,-3", "TO,-3", "MT,-4", "MS,-4", "RO,-4", "RR,-4", "AM,-4", "AC,-5"})
    void states(String state, int hours) {
        assertThat(offset(state, "Qualquer", "01310100")).isEqualTo(hours);
    }

    @ParameterizedTest(name = "{0}, {1}: UTC{3}")
    @DisplayName("as cidades com hora diferente da do estado, com ou sem acento")
    @CsvSource({
            "PE, Fernando de Noronha,                      53990000, -2",
            "pe, FERNANDO DE NORONHA (Distrito Estadual),  53990000, -2",
            "PE, Vila dos Remedios,                        53990000, -2",
            "PE, Recife,                                   50030230, -3",
            "AM, Tabatinga,                                69640000, -5",
            "am, Eirunepé,                                 69880000, -5",
            "AM, ' SAO  PAULO DE OLIVENCA ',               69600000, -5",
            "AM, Jutaí,                                    69660000, -5",
            "AM, Boca do Acre,                             69850000, -4",
            "AM, Lábrea,                                   69830000, -4",
            "AM, Manaus,                                   69005010, -4",
            "SP, Tabatinga,                                14910000, -3"})
    void cities(String state, String city, String zip, int hours) {
        assertThat(offset(state, city, zip)).isEqualTo(hours);
    }

    @Test
    @DisplayName("estado que nao existe, ou ausente: sem resposta, e a loja fica com o fuso que tem")
    void unknown() {
        assertThat(StoreZones.of("XX", "Manaus", "69005010")).isEmpty();
        assertThat(StoreZones.of(null, null, null)).isEmpty();
    }

    private static int offset(String state, String city, String zip) {
        return ZoneId.of(StoreZones.of(state, city, zip).orElseThrow()).getRules().getOffset(NOW).getTotalSeconds() / 3600;
    }
}
