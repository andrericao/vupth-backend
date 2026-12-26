package com.ospaulos.vupth.domain.attendance.service;

import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse;
import com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse;
import com.ospaulos.vupth.api.establishment.dto.response.ProfessionalWithQueueResponse;
import com.ospaulos.vupth.api.queue.dto.response.QueueResponse;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * foto-do-cliente (DEC-218, DEC-220): a foto do cliente na fila so chega ao profissional daquela fila e ao dono da
 * loja. Para os demais (publico, outro cliente, outro profissional) o campo {@code client_photo_url} fica nulo e nao
 * sai no JSON. A URL e a publica de chave aleatoria, a mesma da foto de perfil. Quem nao tem foto, ou e convidado
 * (sem cliente cadastrado), tambem fica sem o campo.
 *
 * <p>So as respostas de REST passam por aqui: o snapshot que vai pelo WebSocket para todos os inscritos
 * nunca leva a foto.</p>
 */
@Service
@RequiredArgsConstructor
public class ClientPhotoService {

    private final UserRepository userRepository;
    private final EstablishmentRepository establishmentRepository;

    /** {@code professionals-with-queue}: o profissional de cada linha ve a sua fila; o dono ve todas. */
    @Transactional(readOnly = true)
    public EstablishmentWithProfessionalsResponse forSnapshot(EstablishmentWithProfessionalsResponse snapshot, UUID viewerId) {
        if (viewerId == null || snapshot == null) {
            return snapshot;
        }
        boolean owner = viewerId.equals(snapshot.ownerId());
        List<ProfessionalWithQueueResponse> professionals = snapshot.professionals();
        boolean anyVisible = owner || professionals.stream().anyMatch(p -> viewerId.equals(p.id()));
        if (!anyVisible) {
            return snapshot;
        }
        Map<UUID, String> photos = photosOf(professionals.stream()
                .filter(p -> owner || viewerId.equals(p.id()))
                .flatMap(p -> Stream.of(Stream.ofNullable(p.currentAttendance()), Stream.ofNullable(p.pausedAttendance()),
                        p.processingList().stream(),
                        p.waitingList() == null ? Stream.<AttendanceInQueueResponse>empty() : p.waitingList().stream())
                        .flatMap(java.util.function.Function.identity()))
                .toList());
        List<ProfessionalWithQueueResponse> result = new ArrayList<>();
        for (ProfessionalWithQueueResponse p : professionals) {
            if (!owner && !viewerId.equals(p.id())) {
                result.add(p);
                continue;
            }
            result.add(p.withAttendances(fill(p.currentAttendance(), photos), fill(p.waitingList(), photos))
                    .withProcessing(fill(p.processingList(), photos), fill(p.pausedAttendance(), photos)));
        }
        return snapshot.withProfessionals(result);
    }

    /** {@code /client-queue/{professionalId}/queue}: so o dono da loja. */
    @Transactional(readOnly = true)
    public QueueResponse forOwnerQueue(QueueResponse queue, UUID viewerId) {
        if (viewerId == null || queue == null || queue.establishmentId() == null || queue.attendancesInQueue() == null) {
            return queue;
        }
        boolean owner = establishmentRepository.findById(queue.establishmentId())
                .map(e -> e.getOwner() != null && viewerId.equals(e.getOwner().getId()))
                .orElse(false);
        if (!owner) {
            return queue;
        }
        return queue.withAttendancesInQueue(fill(queue.attendancesInQueue(), photosOf(queue.attendancesInQueue())));
    }

    private Map<UUID, String> photosOf(List<AttendanceInQueueResponse> rows) {
        List<UUID> ids = rows.stream().map(AttendanceInQueueResponse::clientId).filter(Objects::nonNull).distinct().toList();
        Map<UUID, String> photos = new HashMap<>();
        for (BaseUser u : userRepository.findAllById(ids)) {
            if (u.getProfileImageUrl() != null && !u.getProfileImageUrl().isBlank()) {
                photos.put(u.getId(), u.getProfileImageUrl());
            }
        }
        return photos;
    }

    private static AttendanceInQueueResponse fill(AttendanceInQueueResponse row, Map<UUID, String> photos) {
        if (row == null || row.clientId() == null) {
            return row;
        }
        String url = photos.get(row.clientId());
        return url == null ? row : row.withClientPhotoUrl(url);
    }

    private static List<AttendanceInQueueResponse> fill(List<AttendanceInQueueResponse> rows, Map<UUID, String> photos) {
        return rows == null ? null : rows.stream().map(r -> fill(r, photos)).toList();
    }
}
