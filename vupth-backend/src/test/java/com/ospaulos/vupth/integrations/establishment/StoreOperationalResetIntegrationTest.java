package com.ospaulos.vupth.integrations.establishment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.professional.valueObject.ProfessionalStatus;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** loja-nasce-fechada-e-reset: a loja nova e a loja fechada ficam no mesmo estado: fechada, profissional Fora e fila fechada. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StoreOperationalResetIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;

    private final Faker faker = new Faker();

    private void assertReset(String establishmentId, String professionalId, OpenStatus expected) {
        assertThat(establishmentRepository.findById(UUID.fromString(establishmentId)).orElseThrow().getOpenStatus())
                .isEqualTo(expected);
        Professional professional = professionalRepository.findById(UUID.fromString(professionalId)).orElseThrow();
        assertThat(professional.getWorkStatus()).isEqualTo(ProfessionalStatus.OFF);
        assertThat(professional.getAcceptingNew()).as("fila fechada").isFalse();
        assertThat(professional.getIsAvailable()).as("indisponivel").isFalse();
        assertThat(professional.getClosingGraceUntil()).isNull();
    }

    private void close(String token, String establishmentId, OpenStatus closed) throws Exception {
        mvc.perform(patch("/establishment/{id}/open-status", establishmentId).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"openStatus\":\"" + closed + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("loja nova: fechada, com o profissional Fora, indisponivel e de fila fechada; fechar deixa o mesmo estado, e repetir nao muda")
    void newStoreAndClosedStoreMatch() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), establishmentId, "Beto");

        assertReset(establishmentId, owner.id(), OpenStatus.CLOSED);

        Professional professional = professionalRepository.findById(UUID.fromString(owner.id())).orElseThrow();
        professional.setWorkStatus(ProfessionalStatus.WORKING);
        professional.setAcceptingNew(true);
        professional.setClosingGraceUntil(OffsetDateTime.now().plusMinutes(10));
        professionalRepository.save(professional);
        assertThat(professionalRepository.findById(UUID.fromString(owner.id())).orElseThrow().getIsAvailable()).isTrue();

        close(owner.token(), establishmentId, OpenStatus.CLOSED);
        assertReset(establishmentId, owner.id(), OpenStatus.CLOSED);

        close(owner.token(), establishmentId, OpenStatus.CLOSED);
        assertReset(establishmentId, owner.id(), OpenStatus.CLOSED);
    }

    @Test
    @DisplayName("fechar pega tambem quem estava Fora com a fila aberta, e fechamento temporario vale igual")
    void closingResetsWhoWasAlreadyOff() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        String establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, owner.token()).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner.token(), establishmentId, "Beto");

        Professional professional = professionalRepository.findById(UUID.fromString(owner.id())).orElseThrow();
        professional.setAcceptingNew(true);
        professionalRepository.save(professional);

        close(owner.token(), establishmentId, OpenStatus.TEMPORARILY_CLOSED);

        assertReset(establishmentId, owner.id(), OpenStatus.TEMPORARILY_CLOSED);
    }
}
