package com.ospaulos.vupth.domain.referral.repository;

import com.ospaulos.vupth.domain.referral.model.ReferralCredit;
import com.ospaulos.vupth.domain.referral.model.ReferralShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ReferralCreditRepository extends JpaRepository<ReferralCredit, UUID> {

    boolean existsByClientId(UUID clientId);

    /** Os premios da pessoa, do mais novo ao mais antigo (a lista do Seu dia, premio-em-pendentes). */
    List<ReferralCredit> findByBeneficiaryIdOrderByCreatedAtDesc(UUID beneficiaryId);

    /** Clientes que ja geraram credito na campanha (o limite de pessoas, "as X primeiras"). */
    @Query("SELECT COUNT(DISTINCT c.clientId) FROM ReferralCredit c WHERE c.campaignId = :campaignId")
    long countClientsByCampaign(@Param("campaignId") UUID campaignId);

    /** Clientes indicados por quem gerou o link que ja concluiram o corte com credito. */
    @Query("""
        SELECT COUNT(DISTINCT c.clientId) FROM ReferralCredit c
        WHERE c.beneficiaryId = :userId AND c.share IN :shares
        """)
    long countClientsByBeneficiaryAndShareIn(@Param("userId") UUID userId,
                                             @Param("shares") Collection<ReferralShare> shares);

    /** Clientes indicados por quem gerou o link, nesta campanha, que ja concluiram o corte com credito. */
    @Query("""
        SELECT COUNT(DISTINCT c.clientId) FROM ReferralCredit c
        WHERE c.beneficiaryId = :userId AND c.campaignId = :campaignId AND c.share IN :shares
        """)
    long countClientsByBeneficiaryAndCampaign(@Param("userId") UUID userId, @Param("campaignId") UUID campaignId,
                                              @Param("shares") Collection<ReferralShare> shares);

    /** Dinheiro da pessoa por campanha (dinheiro-por-campanha): a liberar, a receber e ja recebido; sem os premios de teste. */
    interface CampaignMoney {
        UUID getCampaignId();
        BigDecimal getPendingRelease();
        BigDecimal getToReceive();
        BigDecimal getReceived();
    }

    @Query("""
        SELECT c.campaignId AS campaignId,
               COALESCE(SUM(CASE WHEN c.releasedAt IS NULL THEN c.amount ELSE 0 END), 0) AS pendingRelease,
               COALESCE(SUM(CASE WHEN c.releasedAt IS NOT NULL AND c.paidAt IS NULL THEN c.amount ELSE 0 END), 0) AS toReceive,
               COALESCE(SUM(CASE WHEN c.releasedAt IS NOT NULL AND c.paidAt IS NOT NULL THEN c.amount ELSE 0 END), 0) AS received
        FROM ReferralCredit c
        WHERE c.beneficiaryId = :userId AND c.test = false
        GROUP BY c.campaignId
        """)
    List<CampaignMoney> sumMoneyByCampaign(@Param("userId") UUID userId);

    /** O que a pessoa tem a receber: premios ja liberados pelo Andre e ainda nao pagos. */
    @Query("""
        SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c
        WHERE c.beneficiaryId = :userId AND c.paidAt IS NULL AND c.releasedAt IS NOT NULL AND c.test = false
        """)
    BigDecimal sumUnpaidByBeneficiary(@Param("userId") UUID userId);

    /** Premios ganhos que esperam o Andre liberar. */
    @Query("""
        SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c
        WHERE c.beneficiaryId = :userId AND c.releasedAt IS NULL AND c.test = false
        """)
    BigDecimal sumPendingReleaseByBeneficiary(@Param("userId") UUID userId);

    /** Tudo o que a campanha ja premiou (liberado ou nao), para o teto de gasto. */
    @Query("SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c WHERE c.campaignId = :campaignId AND c.test = false")
    BigDecimal sumByCampaign(@Param("campaignId") UUID campaignId);

    /** O que falta pagar, por campanha e por pessoa. */
    @Query("""
        SELECT new com.ospaulos.vupth.domain.referral.repository.ReferralPayoutRow(
            c.campaignId, c.beneficiaryId, SUM(c.amount), COUNT(c))
        FROM ReferralCredit c WHERE c.paidAt IS NULL AND c.releasedAt IS NOT NULL AND c.test = false
        GROUP BY c.campaignId, c.beneficiaryId
        """)
    List<ReferralPayoutRow> findUnpaidPayouts();

    /** O mesmo, so do que foi ganho antes de {@code before} (DEC-404: a semana fechada no domingo). */
    @Query("""
        SELECT new com.ospaulos.vupth.domain.referral.repository.ReferralPayoutRow(
            c.campaignId, c.beneficiaryId, SUM(c.amount), COUNT(c))
        FROM ReferralCredit c WHERE c.paidAt IS NULL AND c.releasedAt IS NOT NULL AND c.test = false AND c.createdAt < :before
        GROUP BY c.campaignId, c.beneficiaryId
        """)
    List<ReferralPayoutRow> findUnpaidPayoutsBefore(@Param("before") OffsetDateTime before);

    @Modifying
    @Query("""
        UPDATE ReferralCredit c SET c.paidAt = :now
        WHERE c.campaignId = :campaignId AND c.beneficiaryId = :userId AND c.paidAt IS NULL AND c.releasedAt IS NOT NULL
          AND c.test = false AND c.createdAt < :before
        """)
    int markPaidBefore(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId, @Param("now") OffsetDateTime now,
                       @Param("before") OffsetDateTime before);

    @Query("""
        SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c
        WHERE c.campaignId = :campaignId AND c.beneficiaryId = :userId AND c.paidAt IS NULL AND c.releasedAt IS NOT NULL
          AND c.test = false AND c.createdAt < :before
        """)
    BigDecimal sumToPayBefore(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId,
                              @Param("before") OffsetDateTime before);

    /** Os premios travados, por campanha e por pessoa, para o Andre decidir o que liberar. */
    @Query("""
        SELECT new com.ospaulos.vupth.domain.referral.repository.ReferralPayoutRow(
            c.campaignId, c.beneficiaryId, SUM(c.amount), COUNT(c))
        FROM ReferralCredit c WHERE c.releasedAt IS NULL AND c.test = false
        GROUP BY c.campaignId, c.beneficiaryId
        """)
    List<ReferralPayoutRow> findPendingRelease();

    /** Libera os premios travados da campanha, de todos; devolve quantos. */
    @Modifying
    @Query("UPDATE ReferralCredit c SET c.releasedAt = :now WHERE c.campaignId = :campaignId AND c.releasedAt IS NULL AND c.test = false")
    int releaseAll(@Param("campaignId") UUID campaignId, @Param("now") OffsetDateTime now);

    /** Libera os premios travados da campanha de uma pessoa; devolve quantos. */
    @Modifying
    @Query("""
        UPDATE ReferralCredit c SET c.releasedAt = :now
        WHERE c.campaignId = :campaignId AND c.releasedAt IS NULL AND c.beneficiaryId = :userId AND c.test = false
        """)
    int releaseFor(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId, @Param("now") OffsetDateTime now);

    /** Marca como pagos os creditos em aberto da pessoa na campanha; devolve quantos. */
    @Modifying
    @Query("""
        UPDATE ReferralCredit c SET c.paidAt = :now
        WHERE c.campaignId = :campaignId AND c.beneficiaryId = :userId AND c.paidAt IS NULL AND c.releasedAt IS NOT NULL AND c.test = false
        """)
    int markPaid(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId, @Param("now") OffsetDateTime now);

    /** O que esta a pagar da pessoa na campanha (pagamento-ao-profissional). */
    @Query("""
        SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c
        WHERE c.campaignId = :campaignId AND c.beneficiaryId = :userId AND c.paidAt IS NULL AND c.releasedAt IS NOT NULL AND c.test = false
        """)
    BigDecimal sumToPay(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId);

    /** O estorno devolve ao "a pagar" os premios daquele pagamento; devolve quantos. */
    @Modifying
    @Query("UPDATE ReferralCredit c SET c.paidAt = NULL WHERE c.campaignId = :campaignId AND c.beneficiaryId = :userId AND c.paidAt = :paidAt")
    int reopen(@Param("campaignId") UUID campaignId, @Param("userId") UUID userId, @Param("paidAt") OffsetDateTime paidAt);

    /** A bonificacao por link que o corte gerou (premio do indicador), liberada ou nao; para o relatorio do Asaas. */
    @Query("SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c WHERE c.attendanceId = :attendanceId AND c.test = false")
    BigDecimal sumByAttendance(@Param("attendanceId") UUID attendanceId);

    /** A bonificacao por link gerada por estes atendimentos (para os totais por conta); a lista nao pode ser vazia. */
    @Query("SELECT COALESCE(SUM(c.amount), 0) FROM ReferralCredit c WHERE c.attendanceId IN :attendanceIds AND c.test = false")
    BigDecimal sumByAttendances(@Param("attendanceIds") java.util.Collection<UUID> attendanceIds);
}
