package com.ospaulos.vupth.domain.campaign.service;

import com.ospaulos.vupth.api.campaign.dto.AdminCampaignFunnel.ByNeighborhood;
import com.ospaulos.vupth.api.campaign.dto.AdminCampaignFunnel.Neighborhood;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * funil-por-bairro (DEC-113): bairro com menos de {@value #MIN_PEOPLE} pessoas nao sai do servidor, vai somado em "outros". Se "outros"
 * tambem ficasse com menos, os menores bairros visiveis entram nele: so omitir a linha a deixaria descobrir, porque o funil ja traz o total.
 */
final class NeighborhoodCount {

    static final int MIN_PEOPLE = 5;

    private NeighborhoodCount() {
    }

    /** {@code withoutAddress}: quem nao tem endereco conta em "outros". */
    static ByNeighborhood hideSmall(List<Neighborhood> counts, long withoutAddress) {
        List<Neighborhood> shown = new ArrayList<>(counts.stream().filter(n -> n.people() >= MIN_PEOPLE)
                .sorted(Comparator.comparingLong(Neighborhood::people).reversed().thenComparing(Neighborhood::neighborhood)).toList());
        long others = withoutAddress + counts.stream().filter(n -> n.people() < MIN_PEOPLE).mapToLong(Neighborhood::people).sum();
        while (others > 0 && others < MIN_PEOPLE && !shown.isEmpty()) {
            others += shown.remove(shown.size() - 1).people();
        }
        return new ByNeighborhood(shown, others < MIN_PEOPLE ? null : others);
    }
}
