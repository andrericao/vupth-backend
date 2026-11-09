package com.ospaulos.vupth.domain.queue.vacancy.model;

import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Monitoramento de vaga (DEC-191): quem nao esta na fila pede para ser avisado se abrir vaga com um profissional (ou qualquer da loja,
 * {@code professionalId} nulo) para um tipo de servico. Nao ocupa a fila, vale ate {@code until} (o fim do expediente) e so vira
 * atendimento ao aceitar uma vaga.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vacancy_watch")
public class VacancyWatch {

    @Id
    private UUID id;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "establishment_id", nullable = false)
    private UUID establishmentId;

    @Column(name = "professional_id")
    private UUID professionalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 40)
    private ServiceItemType serviceType;

    @Column(name = "valid_until", nullable = false)
    private OffsetDateTime until;

    /**
     * 2+ servicos (DEC-191): cada servico e um monitoramento, ligados por {@code groupId}. ANY = "o que vier primeiro" (aceitar um
     * cancela os outros do grupo); ALL = "os dois" (independentes). Nulos com um servico so. Guardados para medir se um pacote vale.
     */
    @Column(name = "group_id")
    private UUID groupId;

    @Column(name = "group_mode", length = 4)
    private String groupMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private VacancyWatchStatus status;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    public boolean activeAt(OffsetDateTime now) {
        return status == VacancyWatchStatus.ACTIVE && until.isAfter(now);
    }
}
