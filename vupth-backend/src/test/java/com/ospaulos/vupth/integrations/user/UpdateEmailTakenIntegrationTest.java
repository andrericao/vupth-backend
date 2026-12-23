package com.ospaulos.vupth.integrations.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.user.dto.request.profile.EmailRequest;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** troca-de-email-repetido: e-mail de outra conta e corpo sem e-mail eram 500; agora 409 e 422, e nada muda na conta. */
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UpdateEmailTakenIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private final Faker faker = new Faker();

    @Test
    @DisplayName("e-mail de outra conta -> 409 EMAIL_NOT_AVAILABLE; o e-mail e a sessao seguem os mesmos")
    void taken_409() throws Exception {
        var other = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);

        mvc.perform(patch("/profile/update-email/me").header("Authorization", user.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new EmailRequest(other.email()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_NOT_AVAILABLE"));

        mvc.perform(get("/profile/me").header("Authorization", user.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(user.email()));
    }

    @Test
    @DisplayName("corpo sem e-mail ou com e-mail em branco -> 422 VALIDATION_ERROR")
    void missing_422() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        for (String body : new String[]{"{}", "{\"email\":null}", "{\"email\":\"\"}"}) {
            mvc.perform(patch("/profile/update-email/me").header("Authorization", user.token())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }
}
