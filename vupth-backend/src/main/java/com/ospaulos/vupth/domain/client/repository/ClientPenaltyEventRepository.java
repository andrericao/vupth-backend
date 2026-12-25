package com.ospaulos.vupth.domain.client.repository;

import com.ospaulos.vupth.domain.client.model.ClientPenaltyEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ClientPenaltyEventRepository extends JpaRepository<ClientPenaltyEvent, UUID> {

    List<ClientPenaltyEvent> findByClientIdOrderByCreatedAtDesc(UUID clientId);

    long countByClientId(UUID clientId);

    /** Multas com valor (D4) do cliente — pendentes, em cobranca ou pagas; quem filtra e o servico. */
    List<ClientPenaltyEvent> findByClientIdAndAmountIsNotNullOrderByCreatedAtAsc(UUID clientId);

    /** Este atendimento ja gerou uma multa deste tipo? (quem pagou o 3o atraso sai sem nova multa) */
    boolean existsByAttendanceIdAndType(UUID attendanceId, com.ospaulos.vupth.domain.client.model.PenaltyType type);

    /** As multas cobertas por um pagamento avulso (pagar-multa-avulso). */
    List<ClientPenaltyEvent> findByPenaltyPaymentId(UUID penaltyPaymentId);

    /** Os eventos que estes atendimentos geraram (atraso, falta): o motivo de nao terem acontecido (DEC-83). */
    List<ClientPenaltyEvent> findByAttendanceIdIn(Collection<UUID> attendanceIds);

    /** Multas carregadas por estes atendimentos (a decomposicao do relatorio). */
    List<ClientPenaltyEvent> findByChargedAttendanceIdInOrderByCreatedAtAsc(Collection<UUID> attendanceIds);

    boolean existsByAttendanceId(UUID attendanceId);

    /** Trava a linha do atendimento ate o fim da transacao. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT 1 FROM attendance WHERE id = :id FOR UPDATE", nativeQuery = true)
    Integer lockAttendance(@org.springframework.data.repository.query.Param("id") UUID attendanceId);

    /**
     * uma-multa-por-atendimento (DEC-498): este atendimento ja gerou multa? Quem vai gravar uma pergunta aqui antes. A trava vem
     * primeiro: dois pedidos ao mesmo tempo (sair tocado duas vezes, sair e o 3o atraso) passam um de cada vez, e o segundo ve a multa.
     */
    default boolean alreadyFined(UUID attendanceId) {
        lockAttendance(attendanceId);
        return existsByAttendanceId(attendanceId);
    }
}
