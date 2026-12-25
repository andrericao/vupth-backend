package com.ospaulos.vupth.integrations.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.attendance.dto.request.AttendanceRequest;
import com.ospaulos.vupth.api.attendance.dto.request.CreateIntentionRequest;
import com.ospaulos.vupth.domain.attendance.AttendanceStatus;
import com.ospaulos.vupth.domain.establishment.repository.EstablishmentRepository;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.serviceItem.valueObject.ServiceItemType;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** contestar-nao-recebi (DEC-304): formulario com comprovante opcional, e-mail ao VUPTH, e o cliente deixa de ser bloqueado. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "vupth.support.inbox-email=caixa@vupth.test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotReceivedContestIntegrationTest {

    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired EstablishmentRepository establishmentRepository;
    @Autowired ProfessionalRepository professionalRepository;
    @MockBean EmailSender emailSender;

    private final Faker faker = new Faker();
    String profToken, profId, establishmentId, clientToken, clientId, attendanceId;
    List<UUID> serviceItemIds;

    @BeforeAll
    void setup() throws Exception {
        var prof = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        profId = prof.id();
        profToken = prof.token();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, profToken).id();
        TestUserUtils.openEstablishment(establishmentRepository, establishmentId);
        TestUserUtils.becomeProfessional(mvc, mapper, faker, profToken, establishmentId, "Beto");
        TestUserUtils.releaseAgenda(tx, professionalRepository, establishmentId);
        TestUserUtils.startShift(professionalRepository, establishmentId);
        serviceItemIds = List.of(UUID.fromString(TestUserUtils.createServiceItem(mvc, mapper, establishmentId, profToken,
                ServiceItemType.CORTE_MAQUINA, "Corte", BigDecimal.valueOf(30)).id()));
        var client = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        clientId = client.id();
        clientToken = client.token();

        AttendanceRequest request = new AttendanceRequest(UUID.fromString(profId), UUID.fromString(establishmentId),
                UUID.fromString(clientId), serviceItemIds, AttendanceStatus.SCHEDULED,
                OffsetDateTime.now().plusMinutes(5), 30, OffsetDateTime.now());
        attendanceId = new JSONObject(mvc.perform(post("/attendances").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", clientToken).content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).getString("id");
    }

    private org.springframework.test.web.servlet.ResultActions contest(String token, MockMultipartFile file) throws Exception {
        var req = multipart("/attendances/{id}/payment/not-received-contest", attendanceId);
        if (file != null) {
            req.file(file);
        }
        return mvc.perform(req.param("reason", "Paguei por Pix às 14h").header("Authorization", token));
    }

    private org.springframework.test.web.servlet.ResultActions intention() throws Exception {
        return mvc.perform(post("/attendances/intentions").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", clientToken)
                .content(mapper.writeValueAsString(new CreateIntentionRequest(
                        UUID.fromString(profId), serviceItemIds, OffsetDateTime.now().plusDays(1)))));
    }

    @Test
    @Order(10)
    @DisplayName("na fila ainda: 409; outro usuario: 403")
    void notFinishedYet() throws Exception {
        contest(clientToken, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_INVALID_STATUS"));
        contest(profToken, null).andExpect(status().isForbidden());
        verifyNoInteractions(emailSender);
    }

    @Test
    @Order(20)
    @DisplayName("finalizado sem pagar: bloqueia; anexo executavel: 422 e nada muda")
    void invalidReceipt() throws Exception {
        mvc.perform(patch("/attendances/{id}/start", attendanceId).header("Authorization", profToken))
                .andExpect(status().isOk());
        mvc.perform(patch("/attendances/{id}/finish", attendanceId).header("Authorization", profToken))
                .andExpect(status().isOk());
        // DEC-531: o "nao recebi" vale sem o "ja paguei"; de novo, 409
        mvc.perform(post("/attendances/{id}/payment/refuse", attendanceId).header("Authorization", profToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        // contestar-some-ao-fechar: quem abre o pagamento depois ainda ve que houve recusa
        mvc.perform(get("/attendances/{id}/payment", attendanceId).header("Authorization", clientToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refused_at").isNotEmpty()).andExpect(jsonPath("$.claimed_at").isEmpty());
        mvc.perform(post("/attendances/{id}/payment/refuse", attendanceId).header("Authorization", profToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_INVALID_STATUS"));
        intention().andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_PENDING"));

        contest(clientToken, new MockMultipartFile("file", "comprovante.exe", "application/octet-stream", "MZ\u0090\u0000".getBytes()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PAYMENT_RECEIPT_INVALID"));
        verifyNoInteractions(emailSender);
    }

    @Test
    @Order(30)
    @DisplayName("contesta com PDF: e-mail com anexo; o cliente deixa de ser bloqueado; contestar de novo, 409")
    void contestSendsMailAndUnblocks() throws Exception {
        byte[] pdf = "%PDF-1.4 comprovante".getBytes();
        contest(clientToken, new MockMultipartFile("file", "c.pdf", "application/pdf", pdf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.contested").value(true));

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<EmailSender.Attachment> file = ArgumentCaptor.forClass(EmailSender.Attachment.class);
        verify(emailSender).sendWithAttachment(eq("caixa@vupth.test"), anyString(), body.capture(), file.capture());
        assertThat(body.getValue()).contains(attendanceId).contains("Paguei por Pix às 14h");
        assertThat(file.getValue().contentType()).isEqualTo("application/pdf");

        mvc.perform(get("/clients/me/pending-payments").header("Authorization", clientToken))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.items[0].contested").value(true));
        intention().andExpect(status().isCreated());

        contest(clientToken, null).andExpect(status().isConflict());
    }

    @Test
    @Order(40)
    @DisplayName("o Recebi do profissional encerra a contestacao")
    void receivedClosesContest() throws Exception {
        mvc.perform(post("/attendances/{id}/payment/confirm", attendanceId).header("Authorization", profToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.refused_at").isEmpty())
                .andExpect(jsonPath("$.contested").value(false));
        verify(emailSender, never()).send(anyString(), anyString(), any());
    }
}
