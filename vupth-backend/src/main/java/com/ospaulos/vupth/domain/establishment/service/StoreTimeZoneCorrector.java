package com.ospaulos.vupth.domain.establishment.service;

import com.ospaulos.vupth.domain.establishment.valueObject.StoreZones;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * fuso-da-loja (DEC-575): a loja cadastrada antes do fuso ficou em Sao Paulo; na subida do servico, cada uma recebe o fuso do endereco
 * que ja tem. Roda antes de o fechamento automatico armar o despertador (ApplicationReadyEvent). Depois da primeira vez nao sobra nada.
 * Loja sem endereco, ou com um estado desconhecido, fica como esta. Falha aqui nao impede o boot.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StoreTimeZoneCorrector implements ApplicationRunner {

    private final JdbcTemplate jdbc;

    private record Store(UUID id, String timeZone, String state, String city, String zipCode) {
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int corrected = correct();
            if (corrected > 0) {
                log.info("[StoreZone] {} loja(s) com o fuso corrigido pelo endereco", corrected);
            }
        } catch (RuntimeException e) {
            log.error("[StoreZone] a correcao do fuso das lojas falhou: {}", e.toString());
        }
    }

    /** Corrige as lojas com fuso diferente do endereco principal; devolve quantas. */
    public int correct() {
        List<Store> stores = jdbc.query("""
                SELECT DISTINCT ON (e.id) e.id, e.time_zone, a.state, a.city, a.zip_code
                  FROM establishment e
                  JOIN establishment_addresses ea ON ea.establishment_id = e.id
                  JOIN addresses a ON a.id = ea.address_id
                 ORDER BY e.id, coalesce(ea.is_main, false) DESC, a.created_at
                """, (rs, i) -> new Store(rs.getObject("id", UUID.class), rs.getString("time_zone"), rs.getString("state"),
                rs.getString("city"), rs.getString("zip_code")));
        int corrected = 0;
        for (Store store : stores) {
            String zone = StoreZones.of(store.state(), store.city(), store.zipCode()).orElse(store.timeZone());
            if (!zone.equals(store.timeZone())) {
                corrected += jdbc.update("UPDATE establishment SET time_zone = ? WHERE id = ?", zone, store.id());
            }
        }
        return corrected;
    }
}
