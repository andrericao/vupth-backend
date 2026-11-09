package com.ospaulos.vupth.integrations.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.serviceItem.dto.request.ServiceItemRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.attendance.repository.AttendanceRepository;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalIntervalRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.queue.offer.repository.SwapOfferRepository;
import com.ospaulos.vupth.domain.queue.vacancy.model.Vacancy;
import com.ospaulos.vupth.domain.queue.vacancy.model.VacancyStatus;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyNoticeRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyRepository;
import com.ospaulos.vupth.domain.queue.vacancy.repository.VacancyWatchRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.push.PushNotificationPublisher;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Integration tests — vaga-parte-3 (DEC-191): o mesmo cliente recebe duas vagas ao mesmo tempo (monitora barba em duas lojas). Aceita a
 * primeira; a segunda e no mesmo horario: 409 VACANCY_TIME_CONFLICT, e ela segue aberta para os outros.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VacancyTwoOffersIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProfessionalRepository professionalRepository;
    @Autowired AttendanceRepository attendanceRepository;
    @Autowired SwapOfferRepository swapOfferRepository;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalIntervalRepository professionalIntervalRepository;
    @Autowired VacancyRepository vacancyRepository;
    @Autowired VacancyWatchRepository watchRepository;
    @Autowired VacancyNoticeRepository noticeRepository;

    @MockBean PushNotificationPublisher pushPublisher;

    private final Faker faker = new Faker();

    private record Shop(String professionalId, String establishmentId, UUID corte, UUID barba) {}

    private record Q(String id, String token) {}

    Shop one, two;

    @BeforeAll
    void setup() throws Exception {
        this.one = shop();
        this.two = shop();
    }

    private Shop shop() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token()).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), establishmentId, "Profissional");
        TestUserUtils.startShift(professionalRepository, establishmentId);
        professionalIntervalRepository.deleteAll(professionalIntervalRepository.findByProfessional_Id(UUID.fromString(owner.id())));
        return new Shop(owner.id(), establishmentId, service(owner.token(), establishmentId, ServiceItemType.CORTE_TESOURA, 40),
                service(owner.token(), establishmentId, ServiceItemType.BARBA, 20));
    }

    private UUID service(String token, String establishmentId, ServiceItemType type, int minutes) throws Exception {
        MvcResult r = mvc.perform(post("/establishment/" + establishmentId + "/service-items")
                        .contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                        .content(mapper.writeValueAsString(new ServiceItemRequest(UUID.fromString(establishmentId), type, type.name(),
                                BigDecimal.valueOf(40), minutes, null, null))))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(new JSONObject(r.getResponse().getContentAsString()).getString("id"));
    }

    @BeforeEach
    @AfterEach
    void clear() {
        noticeRepository.deleteAll();
        vacancyRepository.deleteAll();
        watchRepository.deleteAll();
        swapOfferRepository.deleteAll();
        attendanceRepository.deleteAll();
    }

    private Q enqueue(Shop s, UUID item) throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        AttendanceRequest request = new AttendanceRequest(UUID.fromString(s.professionalId()), UUID.fromString(s.establishmentId()),
                UUID.fromString(client.id()), List.of(item), AttendanceStatus.SCHEDULED, OffsetDateTime.now(), 40, OffsetDateTime.now(), null);
        MvcResult r = mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", client.token()).content(mapper.writeValueAsString(request))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return new Q(new JSONObject(r.getResponse().getContentAsString()).getString("id"), client.token());
    }

    /** A vai para o final: B sobe 40 min e abre a vaga naquela loja. */
    private Vacancy openVacancy(Shop s) throws Exception {
        Q a = enqueue(s, s.corte());
        enqueue(s, s.corte());
        mvc.perform(patch("/attendances/{id}/move-to-end", a.id()).header("Authorization", a.token())).andReturn();
        return vacancyRepository.findAll().stream().filter(v -> v.getProfessionalId().toString().equals(s.professionalId()))
                .findFirst().orElseThrow();
    }

    private void watch(String token, Shop s) throws Exception {
        MvcResult r = mvc.perform(post("/vacancy-watches").contentType(MediaType.APPLICATION_JSON).header("Authorization", token)
                .content(new JSONObject().put("establishment_id", s.establishmentId()).put("service_type", "BARBA").toString()))
                .andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
    }

    private MvcResult accept(String token, Vacancy v, UUID item) throws Exception {
        return mvc.perform(post("/vacancies/{id}/accept", v.getId()).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token).content(new JSONObject().put("service_item_id", item.toString()).toString())).andReturn();
    }

    @Test
    @DisplayName("mesmo cliente em duas ofertas no mesmo horario: leva a 1a; a 2a da 409 VACANCY_TIME_CONFLICT e segue aberta")
    void sameClientTwoOffers() throws Exception {
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        watch(client.token(), one);
        watch(client.token(), two);
        Vacancy first = openVacancy(one);
        Vacancy second = openVacancy(two);

        assertThat(accept(client.token(), first, one.barba()).getResponse().getStatus()).isEqualTo(200);

        MvcResult clash = accept(client.token(), second, two.barba());
        assertThat(clash.getResponse().getStatus()).isEqualTo(409);
        assertThat(new JSONObject(clash.getResponse().getContentAsString()).getString("code")).isEqualTo("VACANCY_TIME_CONFLICT");
        assertThat(vacancyRepository.findById(second.getId()).orElseThrow().getStatus()).isEqualTo(VacancyStatus.OPEN);
    }
}
