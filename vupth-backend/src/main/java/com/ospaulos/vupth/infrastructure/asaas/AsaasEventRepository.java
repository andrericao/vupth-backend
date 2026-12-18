package com.ospaulos.vupth.infrastructure.asaas;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface AsaasEventRepository extends JpaRepository<AsaasEvent, UUID> {

    /** Grava sem explodir se outro pedido gravou o mesmo event_id ao mesmo tempo (webhook repetido). Devolve 1 ou 0. */
    @Modifying
    @Query(value = """
            INSERT INTO asaas_event (id, event_id, event, payment_id, external_reference, value, net_value, status,
                                     billing_type, received_at)
            VALUES (:#{#e.id}, :#{#e.eventId}, :#{#e.event}, :#{#e.paymentId}, :#{#e.externalReference},
                    :#{#e.value}, :#{#e.netValue}, :#{#e.status}, :#{#e.billingType}, :#{#e.receivedAt})
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIgnoringDuplicate(@Param("e") AsaasEvent e);

    /** eventos-para-investigar (DEC-416): os avisos destes tipos no periodo, do mais antigo ao mais novo. */
    List<AsaasEvent> findByEventInAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(
            java.util.Collection<String> events, OffsetDateTime from, OffsetDateTime to);

    List<AsaasEvent> findByPaymentIdOrderByReceivedAtAsc(String paymentId);

    /** Os avisos de cobranca paga cujo atendimento esta sem a parte do profissional ou tambem foi pago a mao, e nao foi estornado. */
    @Query("""
            SELECT e FROM AsaasEvent e, Attendance a
            WHERE a.asaasPaymentId = e.paymentId AND e.event IN :events AND e.receivedAt >= :from AND e.receivedAt < :to
              AND a.refundedAt IS NULL
              AND (a.paymentMarkedBy IS NOT NULL OR a.asaasSplitAmount IS NULL OR a.asaasSplitAmount = 0)
            ORDER BY e.receivedAt
            """)
    List<AsaasEvent> findStrangePaid(@Param("events") java.util.Collection<String> events, @Param("from") OffsetDateTime from,
                                     @Param("to") OffsetDateTime to);

    boolean existsByEventId(String eventId);

    List<AsaasEvent> findByReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(
            OffsetDateTime from, OffsetDateTime to);

    /** Os avisos de um tipo no periodo, do mais antigo ao mais novo (extrato-split-cancelado, DEC-415). */
    List<AsaasEvent> findByEventAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAtAsc(
            String event, OffsetDateTime from, OffsetDateTime to);
}
