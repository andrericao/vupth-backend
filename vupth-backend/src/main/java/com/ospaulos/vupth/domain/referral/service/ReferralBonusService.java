package com.ospaulos.vupth.domain.referral.service;

import com.ospaulos.vupth.api.referral.dto.ReferralBonusResponse;
import com.ospaulos.vupth.api.referral.dto.ReferralBonusResponse.CampaignBonus;
import com.ospaulos.vupth.api.referral.dto.ReferralBonusResponse.DayPayment;
import com.ospaulos.vupth.domain.balance.ProfessionalBalanceService;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;
import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.repository.ReferralCreditRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Os totais da Bonificacao (DEC-479), da mesma fonte de {@code /referrals/me/credits}: cada valor e a soma das linhas de la. */
@Service
@RequiredArgsConstructor
public class ReferralBonusService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final ReferralCreditRepository creditRepository;
    private final CampaignRepository campaignRepository;

    @Transactional(readOnly = true)
    public ReferralBonusResponse bonus(UUID userId, LocalDate dateFrom, LocalDate dateTo) {
        var period = ProfessionalBalanceService.Period.of(dateFrom, dateTo);
        Map<UUID, List<ReferralCredit>> byCampaign = creditRepository.findByBeneficiaryIdOrderByCreatedAtDesc(userId).stream()
                .filter(c -> !c.isTest())
                .collect(Collectors.groupingBy(ReferralCredit::getCampaignId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, Campaign> campaigns = byCampaign.isEmpty() ? Map.of()
                : campaignRepository.findAllById(byCampaign.keySet()).stream()
                .collect(Collectors.toMap(Campaign::getId, Function.identity()));
        List<CampaignBonus> rows = byCampaign.entrySet().stream()
                .map(e -> row(e.getKey(), campaigns.get(e.getKey()), e.getValue(), period)).toList();
        BigDecimal pendingRelease = total(rows, CampaignBonus::pendingRelease);
        BigDecimal toReceive = total(rows, CampaignBonus::toReceive);
        BigDecimal received = total(rows, CampaignBonus::receivedInPeriod);
        BigDecimal open = pendingRelease.add(toReceive);
        return new ReferralBonusResponse(period.from(), period.to(), open.add(received), open, pendingRelease, toReceive, received, rows);
    }

    private static CampaignBonus row(UUID id, Campaign campaign, List<ReferralCredit> credits, ProfessionalBalanceService.Period period) {
        // um premio esta em um so estado, na mesma regra da lista: pago, travado ou a pagar
        List<ReferralCredit> paid = credits.stream().filter(c -> c.getPaidAt() != null).toList();
        List<ReferralCredit> locked = credits.stream().filter(c -> c.getPaidAt() == null && c.getReleasedAt() == null).toList();
        List<ReferralCredit> released = credits.stream().filter(c -> c.getPaidAt() == null && c.getReleasedAt() != null).toList();
        Map<LocalDate, BigDecimal> byDay = new TreeMap<>(Collections.reverseOrder());
        paid.forEach(c -> byDay.merge(BusinessClock.dateAt(c.getPaidAt()), c.getAmount(), BigDecimal::add));
        LocalDate today = BusinessClock.today();
        LocalDate expected = released.stream().map(c -> ProfessionalBalanceService.payoutWednesday(c.getCreatedAt()))
                .filter(d -> !d.isBefore(today)).min(LocalDate::compareTo).orElse(null);
        BigDecimal inPeriod = byDay.entrySet().stream()
                .filter(e -> !e.getKey().isBefore(period.from()) && !e.getKey().isAfter(period.to()))
                .map(Map.Entry::getValue).reduce(ZERO, BigDecimal::add);
        return new CampaignBonus(id, campaign == null ? null : campaign.getName(), campaign == null ? null : campaign.getStartsAt(),
                campaign == null ? null : campaign.getEndsAt(), amount(locked).add(amount(released)), amount(locked), locked.size(),
                amount(released), expected, inPeriod, amount(paid), amount(credits),
                byDay.entrySet().stream().map(e -> new DayPayment(e.getKey(), e.getValue())).toList());
    }

    private static BigDecimal amount(List<ReferralCredit> credits) {
        return credits.stream().map(ReferralCredit::getAmount).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal total(List<CampaignBonus> rows, Function<CampaignBonus, BigDecimal> part) {
        return rows.stream().map(part).reduce(ZERO, BigDecimal::add);
    }
}
