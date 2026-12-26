package com.ospaulos.vupth.integrations.interval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONArray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Pausas e servicos: so o proprio profissional (ou o ADMIN), em todas as rotas. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OwnRoutesIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;

    private final Faker faker = new Faker();
    private String proId, pro, owner, colleague, outsider, lunch;

    @BeforeEach
    void setup() throws Exception {
        var o = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        owner = o.token();
        String store = TestUserUtils.becomeOwner(mvc, mapper, faker, owner).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, owner, store);
        var p = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        proId = p.id();
        pro = p.token();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, pro, store);
        colleague = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, colleague, store);
        outsider = TestUserUtils.registerAndLoginUser(mvc, mapper, faker).token();
        String other = TestUserUtils.becomeOwner(mvc, mapper, faker, outsider).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, outsider, other);
        lunch = new JSONArray(list(pro)).getJSONObject(0).getString("intervalId");
    }

    private String base() {
        return "/api/v1/professionals/" + proId + "/intervals";
    }

    private String list(String token) throws Exception {
        return mvc.perform(get(base()).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("Authorization", token));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder recurring() {
        return json(post(base() + "/recurring"),
                "{\"durationMinutes\":15,\"fixedStartTime\":\"16:00\",\"recurrencePattern\":\"DAILY\",\"description\":\"Cafe\"}");
    }

    private MockHttpServletRequestBuilder service(String name) {
        return json(post("/professional-queue/" + proId + "/add-service-items"),
                "{\"serviceItemType\":\"CORTE_MAQUINA\",\"customName\":\"" + name + "\",\"price\":30.00,\"estimatedMinutes\":30}");
    }

    /** Todas as rotas de pausa, mais a de criar servico. */
    private List<MockHttpServletRequestBuilder> routes() {
        return List.of(get(base()), recurring(),
                json(post(base() + "/unexpected"), "{\"durationMinutes\":15,\"startTime\":\"" + OffsetDateTime.now().plusMinutes(5) + "\"}"),
                json(patch(base() + "/" + lunch), "{\"durationMinutes\":10}"),
                patch(base() + "/next/start"), patch(base() + "/" + lunch + "/start"), patch(base() + "/" + lunch + "/finish"),
                patch(base() + "/" + lunch + "/skip"), delete(base() + "/" + lunch + "/skip"), delete(base() + "/" + lunch),
                service("Invasor"));
    }

    @Test
    @DisplayName("colega da mesma loja, profissional de outra loja e o dono da loja: 403 em todas as rotas, e nada muda")
    void othersAreRefusedEverywhere() throws Exception {
        String before = list(pro);
        for (String token : List.of(colleague, outsider, owner)) {
            for (MockHttpServletRequestBuilder route : routes()) {
                send(route, token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
        }
        assertThat(mapper.readTree(list(pro))).isEqualTo(mapper.readTree(before));
        String services = mvc.perform(get("/professional/" + proId + "/service-items")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(services).doesNotContain("Invasor");
    }

    @Test
    @DisplayName("o proprio profissional segue criando, pulando e apagando a pausa e criando servico")
    void theProfessionalKeepsAccess() throws Exception {
        send(recurring(), pro).andExpect(status().isCreated());
        send(patch(base() + "/" + lunch + "/skip"), pro).andExpect(status().isOk());
        send(delete(base() + "/" + lunch + "/skip"), pro).andExpect(status().isOk());
        send(delete(base() + "/" + lunch), pro).andExpect(status().isNoContent());
        send(service("Corte do proprio"), pro).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("ADMIN segue como antes: le e cria pausa; criar servico continua so do profissional")
    void adminKeepsAccess() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        BaseUser base = userRepository.findById(UUID.fromString(user.id())).orElseThrow();
        base.addRole(RoleType.ADMIN);
        userRepository.save(base);
        list(user.token());
        send(recurring(), user.token()).andExpect(status().isCreated());
        // Criar servico ja era recusado a quem so e ADMIN: a rota exige o papel de profissional.
        send(service("Corte do admin"), user.token()).andExpect(status().isForbidden());
    }
}
