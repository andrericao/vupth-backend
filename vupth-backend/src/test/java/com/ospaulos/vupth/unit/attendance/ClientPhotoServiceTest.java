package com.ospaulos.vupth.unit.attendance;

import com.ospaulos.vupth.api.attendance.dto.response.AttendanceInQueueResponse;
import com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse;
import com.ospaulos.vupth.api.establishment.dto.response.ProfessionalWithQueueResponse;
import com.ospaulos.vupth.api.queue.dto.response.QueueResponse;
import com.ospaulos.vupth.domain.attendance.service.ClientPhotoService;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.owner.model.Owner;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("ClientPhotoService — foto do cliente so para o profissional da fila e o dono (DEC-218/220)")
class ClientPhotoServiceTest {

    private static final String PHOTO = "https://cdn/profile/abc/xyz.jpg";

    private final UserRepository users = mock(UserRepository.class);
    private final EstablishmentRepository establishments = mock(EstablishmentRepository.class);
    private final ClientPhotoService service = new ClientPhotoService(users, establishments);

    private final UUID ownerId = UUID.randomUUID();
    private final UUID proA = UUID.randomUUID();
    private final UUID proB = UUID.randomUUID();
    private final UUID clientWithPhoto = UUID.randomUUID();
    private final UUID clientNoPhoto = UUID.randomUUID();
    private final UUID establishmentId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        BaseUser withPhoto = mock(BaseUser.class);
        when(withPhoto.getId()).thenReturn(clientWithPhoto);
        when(withPhoto.getProfileImageUrl()).thenReturn(PHOTO);
        BaseUser noPhoto = mock(BaseUser.class);
        when(noPhoto.getId()).thenReturn(clientNoPhoto);
        when(noPhoto.getProfileImageUrl()).thenReturn(null);
        when(users.findAllById(any())).thenReturn(List.of(withPhoto, noPhoto));
    }

    private AttendanceInQueueResponse row(UUID clientId) {
        return new AttendanceInQueueResponse(UUID.randomUUID(), establishmentId, "Loja", proA, "Pro", clientId, "Ana",
                List.of(), null, null, null, null, null, false, null, false, null, null, null, "America/Sao_Paulo");
    }

    private ProfessionalWithQueueResponse pro(UUID id, AttendanceInQueueResponse current, List<AttendanceInQueueResponse> waiting) {
        return new ProfessionalWithQueueResponse(id, "Pro", null, null, true, null, true, null, current, waiting,
                waiting.size(), 0, null, 0, List.of(), null, null, null, true, null);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("quem esta agindo e quem a revisao pausou tambem levam a foto, so para o profissional da fila e o dono")
    void actingAndPausedGetPhotos() {
        ProfessionalWithQueueResponse acting = pro(proA, null, List.of())
                .withProcessing(List.of(row(clientWithPhoto)), row(clientWithPhoto));
        var snapshot = snapshot().withProfessionals(List.of(acting));

        var forOwner = service.forSnapshot(snapshot, ownerId).professionals().get(0);
        assertThat(forOwner.processingList().get(0).clientPhotoUrl()).isEqualTo(PHOTO);
        assertThat(forOwner.pausedAttendance().clientPhotoUrl()).isEqualTo(PHOTO);
        var forStranger = service.forSnapshot(snapshot, UUID.randomUUID()).professionals().get(0);
        assertThat(forStranger.processingList().get(0).clientPhotoUrl()).isNull();
    }

    private EstablishmentWithProfessionalsResponse snapshot() {
        return new EstablishmentWithProfessionalsResponse(establishmentId, "Loja", null, java.util.Set.of(), ownerId,
                "OPEN", true, 3, 2,
                List.of(pro(proA, row(clientWithPhoto), List.of(row(clientNoPhoto))),
                        pro(proB, null, List.of(row(clientWithPhoto)))), "America/Sao_Paulo");
    }

    @Test
    @DisplayName("sem login: nada muda e o banco nem e consultado")
    void anonymous() {
        var in = snapshot();
        assertThat(service.forSnapshot(in, null)).isSameAs(in);
        verifyNoInteractions(users);
    }

    @Test
    @DisplayName("o profissional ve a foto so na propria fila; a do outro profissional fica sem")
    void professionalSeesOnlyHisQueue() {
        var out = service.forSnapshot(snapshot(), proA);
        assertThat(out.professionals().get(0).currentAttendance().clientPhotoUrl()).isEqualTo(PHOTO);
        assertThat(out.professionals().get(0).waitingList().get(0).clientPhotoUrl()).isNull(); // cliente sem foto
        assertThat(out.professionals().get(1).waitingList().get(0).clientPhotoUrl()).isNull(); // fila do outro
    }

    @Test
    @DisplayName("o dono ve a foto nas filas de todos os profissionais da loja")
    void ownerSeesAll() {
        var out = service.forSnapshot(snapshot(), ownerId);
        assertThat(out.professionals().get(0).currentAttendance().clientPhotoUrl()).isEqualTo(PHOTO);
        assertThat(out.professionals().get(1).waitingList().get(0).clientPhotoUrl()).isEqualTo(PHOTO);
    }

    @Test
    @DisplayName("outro usuario logado (um cliente qualquer): sem foto em lugar nenhum")
    void strangerSeesNothing() {
        var in = snapshot();
        assertThat(service.forSnapshot(in, UUID.randomUUID())).isSameAs(in);
    }

    @Test
    @DisplayName("convidado (sem cliente cadastrado) fica sem o campo")
    void guestWithoutClient() {
        var in = new EstablishmentWithProfessionalsResponse(establishmentId, "Loja", null, java.util.Set.of(), ownerId,
                "OPEN", true, 1, 1, List.of(pro(proA, null, List.of(row(null)))), "America/Sao_Paulo");
        var out = service.forSnapshot(in, ownerId);
        assertThat(out.professionals().get(0).waitingList().get(0).clientPhotoUrl()).isNull();
    }

    @Test
    @DisplayName("/client-queue: so o dono da loja recebe a foto")
    void clientQueueOnlyOwner() {
        Establishment e = mock(Establishment.class);
        Owner o = mock(Owner.class);
        when(o.getId()).thenReturn(ownerId);
        when(e.getOwner()).thenReturn(o);
        when(establishments.findById(establishmentId)).thenReturn(Optional.of(e));
        QueueResponse q = new QueueResponse(proA, "Pro", establishmentId, "Loja", 1,
                List.of(row(clientWithPhoto)), 0, 0, 0, null);

        assertThat(service.forOwnerQueue(q, ownerId).attendancesInQueue().get(0).clientPhotoUrl()).isEqualTo(PHOTO);
        assertThat(service.forOwnerQueue(q, proA)).isSameAs(q); // o profissional nao recebe por esta rota
        assertThat(service.forOwnerQueue(q, null)).isSameAs(q);
    }

    @Test
    @DisplayName("o JSON omite client_photo_url quando nulo e traz quando preenchido")
    void jsonOmitsNull() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        assertThat(mapper.writeValueAsString(row(clientWithPhoto))).doesNotContain("client_photo_url");
        assertThat(mapper.writeValueAsString(row(clientWithPhoto).withClientPhotoUrl(PHOTO)))
                .contains("\"client_photo_url\":\"" + PHOTO + "\"");
    }
}
