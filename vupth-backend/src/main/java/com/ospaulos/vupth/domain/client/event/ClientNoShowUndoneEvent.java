package com.ospaulos.vupth.domain.client.event;

import java.util.UUID;

/** O profissional desfez o "Nao chegou" deste atendimento: a ocorrencia que ele gravou sai (ClientAbsenceService). */
public record ClientNoShowUndoneEvent(UUID attendanceId) {
}
