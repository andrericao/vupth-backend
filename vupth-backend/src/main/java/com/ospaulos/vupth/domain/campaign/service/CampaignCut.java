package com.ospaulos.vupth.domain.campaign.service;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.campaign.model.Campaign;
import com.ospaulos.vupth.domain.campaign.repository.CampaignRepository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * campanha-no-corte (DEC-202): o atendimento que veio de campanha mostra o nome dela e diz se a campanha paga o profissional.
 * Sem campanha nada muda: nome nulo e {@code false}.
 */
public final class CampaignCut {

    private CampaignCut() {
    }

    /** O nome de cada campanha usada nos atendimentos, numa consulta so. Sem repositorio (teste de unidade) ou sem cupom: vazio. */
    public static Map<UUID, String> names(CampaignRepository repository, Collection<Attendance> attendances) {
        if (repository == null || attendances == null) {
            return Map.of();
        }
        List<UUID> ids = attendances.stream().map(Attendance::getCouponCampaignId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return repository.findAllById(ids).stream()
                .filter(c -> c.getName() != null)
                .collect(Collectors.toMap(Campaign::getId, Campaign::getName, (a, b) -> a));
    }

    /** O nome da campanha deste atendimento; nulo sem campanha. */
    public static String nameOf(Map<UUID, String> names, Attendance attendance) {
        return attendance.getCouponCampaignId() == null ? null : names.get(attendance.getCouponCampaignId());
    }

    /**
     * A campanha paga o profissional neste corte? Sim quando ha desconto de campanha e o que o cliente paga fica abaixo do que
     * o profissional estipulou (a conta do {@code app_pays}, DEC-127); em servico legado (sem divisao), o desconto inteiro.
     * Corte de teste (DEC-106) nao gera repasse.
     */
    public static boolean paysProfessional(Attendance a) {
        if (a.getCouponCampaignId() == null || a.getDiscount() == null || a.getDiscount().signum() <= 0 || a.isTest()
                || a.benefitsOnHold()) {
            return false;
        }
        if (a.getProReceives() == null) {
            return true;
        }
        BigDecimal total = a.getTotalValue() == null ? BigDecimal.ZERO : a.getTotalValue();
        return a.getProReceives().compareTo(total.subtract(a.getDiscount())) > 0;
    }
}
