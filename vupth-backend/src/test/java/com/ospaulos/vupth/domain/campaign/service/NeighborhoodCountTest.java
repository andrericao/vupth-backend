package com.ospaulos.vupth.domain.campaign.service;

import com.ospaulos.vupth.api.campaign.dto.AdminCampaignFunnel.Neighborhood;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("funil-por-bairro (DEC-113): bairro e outros com menos de 5 pessoas nao saem")
class NeighborhoodCountTest {

    private static Neighborhood of(String name, long people) {
        return new Neighborhood(name, "Sao Paulo", "SP", people);
    }

    @Test
    @DisplayName("5 aparece; 4 vai para outros; outros com 5 ou mais aparece")
    void fourAndFive() {
        var result = NeighborhoodCount.hideSmall(List.of(of("Centro", 5), of("Mooca", 4), of("Lapa", 1), of("Penha", 9)), 0);
        assertThat(result.items()).containsExactly(of("Penha", 9), of("Centro", 5));
        assertThat(result.others()).isEqualTo(5);
    }

    @Test
    @DisplayName("outros com 4 leva junto o menor bairro visivel: pela soma nao se descobre a linha escondida")
    void smallOthersTakesTheSmallestShown() {
        var result = NeighborhoodCount.hideSmall(List.of(of("Centro", 5), of("Penha", 9), of("Mooca", 4)), 0);
        assertThat(result.items()).containsExactly(of("Penha", 9));
        assertThat(result.others()).isEqualTo(9);
    }

    @Test
    @DisplayName("quem nao tem endereco conta em outros")
    void withoutAddress() {
        var result = NeighborhoodCount.hideSmall(List.of(of("Centro", 5), of("Mooca", 4)), 1);
        assertThat(result.items()).containsExactly(of("Centro", 5));
        assertThat(result.others()).isEqualTo(5);
    }

    @Test
    @DisplayName("nada escondido: sem outros; menos de 5 na campanha toda ou ninguem: nada sai")
    void nothingToHideOrTooFew() {
        assertThat(NeighborhoodCount.hideSmall(List.of(of("Centro", 5)), 0).others()).isNull();
        assertThat(NeighborhoodCount.hideSmall(List.of(of("Centro", 5)), 0).items()).hasSize(1);
        var few = NeighborhoodCount.hideSmall(List.of(of("Centro", 3)), 1);
        assertThat(few.items()).isEmpty();
        assertThat(few.others()).isNull();
        assertThat(NeighborhoodCount.hideSmall(List.of(), 0).items()).isEmpty();
    }
}
