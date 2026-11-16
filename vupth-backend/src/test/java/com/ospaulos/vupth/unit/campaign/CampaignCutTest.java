package com.ospaulos.vupth.unit.campaign;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.campaign.service.CampaignCut;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** campanha-no-corte (DEC-202): o nome da campanha do corte e se ela paga o profissional; sem campanha nada muda. */
class CampaignCutTest {

    private static Attendance cut(UUID campaign, String total, String proReceives, String discount, boolean test) {
        Attendance a = new Attendance();
        a.setId(UUID.randomUUID());
        a.setCouponCampaignId(campaign);
        a.setTotalValue(new BigDecimal(total));
        ReflectionTestUtils.setField(a, "proReceives", proReceives == null ? null : new BigDecimal(proReceives));
        a.setDiscount(new BigDecimal(discount));
        a.setTest(test);
        return a;
    }

    @Test
    @DisplayName("os nomes vem numa consulta so, das campanhas usadas; sem campanha (ou sem repositorio) nao consulta")
    void names() {
        CampaignRepository repo = mock(CampaignRepository.class);
        UUID id = UUID.randomUUID();
        Campaign c = new Campaign();
        c.setId(id);
        c.setName("Black Friday");
        Campaign unnamed = new Campaign();
        unnamed.setId(UUID.randomUUID());
        when(repo.findAllById(any())).thenReturn(List.of(c, unnamed));

        Attendance with = cut(id, "32.90", "30.00", "10.00", false);
        Attendance same = cut(id, "32.90", "30.00", "10.00", false);
        Attendance without = cut(null, "32.90", "30.00", "0.00", false);
        Map<UUID, String> names = CampaignCut.names(repo, List.of(with, same, without));
        verify(repo).findAllById(List.of(id));
        assertThat(CampaignCut.nameOf(names, with)).isEqualTo("Black Friday");
        assertThat(CampaignCut.nameOf(names, without)).isNull();
        assertThat(names).doesNotContainKey(unnamed.getId());

        CampaignRepository untouched = mock(CampaignRepository.class);
        assertThat(CampaignCut.names(untouched, List.of(without))).isEmpty();
        verify(untouched, never()).findAllById(any());
        assertThat(CampaignCut.names(null, List.of(with))).isEmpty();
        assertThat(CampaignCut.names(untouched, null)).isEmpty();
    }

    @Test
    @DisplayName("paga o profissional quando o cliente paga abaixo do que ele estipulou (DEC-127); nao no teste, sem desconto ou sem campanha")
    void paysProfessional() {
        UUID id = UUID.randomUUID();
        assertThat(CampaignCut.paysProfessional(cut(id, "32.90", "30.00", "10.00", false))).as("22,90 < 30,00").isTrue();
        assertThat(CampaignCut.paysProfessional(cut(id, "32.90", "30.00", "2.00", false))).as("a tarifa absorve: 30,90 >= 30,00").isFalse();
        assertThat(CampaignCut.paysProfessional(cut(id, "30.00", null, "5.00", false))).as("legado: o desconto inteiro").isTrue();
        assertThat(CampaignCut.paysProfessional(cut(id, "32.90", "30.00", "10.00", true))).as("corte de teste").isFalse();
        assertThat(CampaignCut.paysProfessional(cut(id, "32.90", "30.00", "0.00", false))).as("sem desconto").isFalse();
        assertThat(CampaignCut.paysProfessional(cut(null, "32.90", "30.00", "10.00", false))).as("sem campanha").isFalse();
        Attendance nullDiscount = cut(id, "32.90", "30.00", "10.00", false);
        nullDiscount.setDiscount(null);
        assertThat(CampaignCut.paysProfessional(nullDiscount)).isFalse();
        Attendance nullTotal = cut(id, "32.90", "30.00", "10.00", false);
        nullTotal.setTotalValue(null);
        assertThat(CampaignCut.paysProfessional(nullTotal)).as("sem total, o cliente paga 0 < 30").isTrue();
    }
}
