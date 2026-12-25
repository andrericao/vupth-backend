package com.ospaulos.vupth.integrations.service_item;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.domain.feature.AppFeature;
import com.ospaulos.vupth.domain.feature.AppFeatureRepository;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.OffsetDateTime;
import java.util.List;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** deixar-agindo (DEC-539/540), cenarios 1 a 3 da bateria pela rota: o servico com os dois tempos, atras da chave. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ServiceProcessingTimeIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired AppFeatureRepository features;

    private final Faker faker = new Faker();
    private String token;
    private String professionalId;
    private String establishmentId;

    @BeforeAll
    void setup() throws Exception {
        var owner = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        token = owner.token();
        professionalId = owner.id();
        establishmentId = TestUserUtils.becomeOwner(mvc, mapper, faker, token).id();
        TestUserUtils.becomeProfessional(mvc, mapper, faker, token, establishmentId);
    }

    @AfterEach
    void keyOff() {
        setKey(false);
    }

    private void setKey(boolean on) {
        AppFeature f = features.findById("deixar_agindo").orElseThrow();
        f.apply(on, on ? 100 : 0, List.of(), List.of(), List.of(), null, OffsetDateTime.now());
        features.save(f);
    }

    private ResultActions create(String name, int total, Integer application) throws Exception {
        JSONObject body = new JSONObject().put("establishmentId", establishmentId).put("serviceItemType", "CORTE_MAQUINA")
                .put("customName", name).put("price", 80).put("estimatedMinutes", total);
        if (application != null) {
            body.put("application_minutes", application);
        }
        return mvc.perform(post("/establishment/{id}/service-items", establishmentId).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private ResultActions edit(String id, JSONObject body) throws Exception {
        return mvc.perform(patch("/professional-queue/{p}/service-items/{i}", professionalId, id).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    @Test
    @DisplayName("a chave nasce desligada: servico comum como hoje; com o tempo de aplicacao, 404 PROCESSING_DISABLED")
    void keyOff_nothingChanges() throws Exception {
        create("Corte comum", 30, null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.estimatedMinutes").value(30))
                .andExpect(jsonPath("$.application_minutes").value(nullValue()));
        create("Pintura sem chave", 60, 15).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PROCESSING_DISABLED"));
    }

    @Test
    @DisplayName("ligada: cria, lista, edita e volta a comum; tempo que nao cabe e 422 e nao muda nada")
    void keyOn_fullCycle() throws Exception {
        setKey(true);
        String id = new JSONObject(create("Pintura", 60, 15).andExpect(status().isCreated())
                .andExpect(jsonPath("$.estimatedMinutes").value(60))
                .andExpect(jsonPath("$.application_minutes").value(15))
                .andReturn().getResponse().getContentAsString()).getString("id");

        create("Pintura igual ao total", 60, 60).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SERVICE_APPLICATION_TIME_INVALID"));
        edit(id, new JSONObject().put("estimatedMinutes", 10)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SERVICE_APPLICATION_TIME_INVALID"));

        mvc.perform(get("/professional/{p}/service-items", professionalId).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].application_minutes", hasItem(15)))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].estimatedMinutes", hasItem(60)));

        edit(id, new JSONObject().put("application_minutes", 20)).andExpect(status().isOk())
                .andExpect(jsonPath("$.application_minutes").value(20));
        edit(id, new JSONObject().put("finishing_minutes", 10)).andExpect(status().isOk())
                .andExpect(jsonPath("$.application_minutes").value(20))
                .andExpect(jsonPath("$.finishing_minutes").value(10));
        edit(id, new JSONObject().put("finishing_minutes", 40)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SERVICE_APPLICATION_TIME_INVALID"));
        mvc.perform(get("/professional/{p}/service-items", professionalId).header("Authorization", token))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].finishing_minutes", hasItem(10)));
        edit(id, new JSONObject().put("clear_application_minutes", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.application_minutes").value(nullValue()))
                .andExpect(jsonPath("$.finishing_minutes").value(nullValue()))
                .andExpect(jsonPath("$.estimatedMinutes").value(60));
    }
}
