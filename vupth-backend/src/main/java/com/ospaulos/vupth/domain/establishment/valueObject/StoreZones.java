package com.ospaulos.vupth.domain.establishment.valueObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.Map.entry;

/**
 * O fuso do lugar onde a loja esta (fuso-da-loja, DEC-575): o do estado, com duas excecoes por cidade: Fernando de Noronha (PE) e o
 * oeste do Amazonas.
 */
public final class StoreZones {

    private static final Map<String, String> BY_STATE = Map.ofEntries(
            entry("SP", "America/Sao_Paulo"), entry("RJ", "America/Sao_Paulo"), entry("MG", "America/Sao_Paulo"),
            entry("ES", "America/Sao_Paulo"), entry("PR", "America/Sao_Paulo"), entry("SC", "America/Sao_Paulo"),
            entry("RS", "America/Sao_Paulo"), entry("GO", "America/Sao_Paulo"), entry("DF", "America/Sao_Paulo"),
            entry("BA", "America/Bahia"), entry("SE", "America/Maceio"), entry("AL", "America/Maceio"), entry("PE", "America/Recife"),
            entry("PB", "America/Fortaleza"), entry("RN", "America/Fortaleza"), entry("CE", "America/Fortaleza"),
            entry("PI", "America/Fortaleza"), entry("MA", "America/Fortaleza"),
            entry("PA", "America/Belem"), entry("AP", "America/Belem"), entry("TO", "America/Araguaina"),
            entry("MT", "America/Cuiaba"), entry("MS", "America/Campo_Grande"), entry("RO", "America/Porto_Velho"),
            entry("RR", "America/Boa_Vista"), entry("AM", "America/Manaus"), entry("AC", "America/Rio_Branco"));

    /**
     * As cidades do Amazonas que usam a hora do Acre (UTC-5). A lei (12.876/2013) so traca a linha Tabatinga-Porto Acre; aqui vale a hora
     * que a cidade usa: Boca do Acre, Labrea e Pauini seguem Manaus.
     */
    private static final Set<String> WEST_AMAZONAS = Set.of("amatura", "atalaia do norte", "benjamin constant", "eirunepe", "envira",
            "guajara", "ipixuna", "itamarati", "jutai", "sao paulo de olivenca", "tabatinga");

    private static final String NORONHA_CITY = "fernando de noronha";
    private static final String NORONHA_ZIP = "53990";

    private StoreZones() {
    }

    /** O nome do fuso; vazio se a sigla do estado nao existe (a loja fica com o fuso que tem). */
    public static Optional<String> of(String state, String city, String zipCode) {
        String uf = state == null ? "" : state.trim().toUpperCase(Locale.ROOT);
        String town = plain(city);
        if (uf.equals("PE") && (town.startsWith(NORONHA_CITY) || zipCode != null && zipCode.startsWith(NORONHA_ZIP))) {
            return Optional.of("America/Noronha");
        }
        if (uf.equals("AM") && WEST_AMAZONAS.contains(town)) {
            return Optional.of("America/Eirunepe");
        }
        return Optional.ofNullable(BY_STATE.get(uf));
    }

    /** Sem acento, em minusculas e com um espaco so: a cidade e digitada pelo dono. */
    private static String plain(String city) {
        return city == null ? "" : Normalizer.normalize(city, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }
}
