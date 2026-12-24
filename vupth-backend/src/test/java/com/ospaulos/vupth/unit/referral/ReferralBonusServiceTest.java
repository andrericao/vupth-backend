package com.ospaulos.vupth.unit.referral;

import com.ospaulos.vupth.api.referral.dto.ReferralBonusResponse;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.repository.ReferralCreditRepository;
import com.ospaulos.vupth.domain.referral.service.ReferralBonusService;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("totais da Bonificacao (DEC-479)")
class ReferralBonusServiceTest {

    private final ReferralCreditRepository credits = mock(ReferralCreditRepository.class);
    private final CampaignRepository campaigns = mock(CampaignRepository.class);
    private final ReferralBonusService service = new ReferralBonusService(credits, campaigns);
    private final UUID me = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final LocalDate today = BusinessClock.today();

    private ReferralCredit credit(UUID campaign, String amount, OffsetDateTime released, OffsetDateTime paid, boolean test) {
        ReferralCredit c = mock(ReferralCredit.class);
        when(c.getCampaignId()).thenReturn(campaign);
        when(c.getAmount()).thenReturn(new BigDecimal(amount));
        when(c.getCreatedAt()).thenReturn(OffsetDateTime.now());
        when(c.getReleasedAt()).thenReturn(released);
        when(c.getPaidAt()).thenReturn(paid);
        when(c.isTest()).thenReturn(test);
        return c;
    }

    @Test
    @DisplayName("soma por estado, por campanha e por dia; premio de teste fora; as linhas somam os totais")
    void sums() {
        OffsetDateTime now = OffsetDateTime.now();
        // 23h30 em Brasilia ja e o dia seguinte em UTC: vale o dia de Brasilia
        OffsetDateTime lateYesterday = BusinessClock.at(today.minusDays(1), LocalTime.of(23, 30));
        OffsetDateTime old = BusinessClock.at(today.minusDays(40), LocalTime.NOON);
        List<ReferralCredit> rows = List.of(
                credit(first, "0.01", null, null, false), credit(first, "7.10", now, null, false),
                credit(first, "23.90", now, lateYesterday, false), credit(first, "1.00", now, lateYesterday, false),
                credit(first, "10.00", old, old, false), credit(second, "1280.00", null, null, false),
                credit(second, "99.00", now, now, true));
        when(credits.findByBeneficiaryIdOrderByCreatedAtDesc(me)).thenReturn(rows);
        Campaign c = new Campaign();
        c.setId(first);
        c.setName("Verao");
        when(campaigns.findAllById(any())).thenReturn(List.of(c));

        ReferralBonusResponse b = service.bonus(me, today.minusDays(1), today);

        assertThat(b.pendingRelease()).isEqualByComparingTo("1280.01");
        assertThat(b.toReceive()).isEqualByComparingTo("7.10");
        assertThat(b.open()).isEqualByComparingTo("1287.11");
        assertThat(b.receivedInPeriod()).isEqualByComparingTo("24.90");
        assertThat(b.total()).isEqualByComparingTo("1312.01");
        assertThat(b.campaigns()).hasSize(2);
        var one = b.campaigns().get(0);
        assertThat(one.name()).isEqualTo("Verao");
        assertThat(one.pendingReleaseCount()).isEqualTo(1);
        assertThat(one.received()).isEqualByComparingTo("34.90");
        assertThat(one.totalAllTime()).as("de sempre: nao segue o periodo").isEqualByComparingTo("42.01");
        assertThat(one.expectedOn()).isEqualTo(ProfessionalBalanceService.payoutWednesday(now));
        assertThat(one.payments()).extracting(ReferralBonusResponse.DayPayment::day).containsExactly(today.minusDays(1), today.minusDays(40));
        assertThat(one.payments().get(0).amount()).isEqualByComparingTo("24.90");
        var two = b.campaigns().get(1);
        assertThat(two.name()).as("campanha que nao existe mais").isNull();
        assertThat(two.received()).as("premio de teste fora").isEqualByComparingTo("0");
        assertThat(two.expectedOn()).isNull();
        // DEC-479: a soma das linhas e o total mostrado
        for (var r : b.campaigns()) {
            assertThat(r.open().add(r.received())).isEqualByComparingTo(r.totalAllTime());
            assertThat(r.payments().stream().map(ReferralBonusResponse.DayPayment::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo(r.received());
        }
        assertThat(one.open().add(two.open())).isEqualByComparingTo(b.open());
    }

    @Test
    @DisplayName("sem premios: tudo zero e lista vazia; sem datas, o mes corrente")
    void empty() {
        when(credits.findByBeneficiaryIdOrderByCreatedAtDesc(me)).thenReturn(List.of());
        ReferralBonusResponse b = service.bonus(me, null, null);
        assertThat(b.total()).isEqualByComparingTo("0");
        assertThat(b.campaigns()).isEmpty();
        assertThat(b.dateFrom()).isEqualTo(today.withDayOfMonth(1));
    }
}
