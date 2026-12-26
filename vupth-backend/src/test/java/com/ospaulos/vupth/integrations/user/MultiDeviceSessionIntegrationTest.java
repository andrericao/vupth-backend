package com.ospaulos.vupth.integrations.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javafaker.Faker;
import com.ospaulos.vupth.VupthApplication;
import com.ospaulos.vupth.api.user.dto.request.auth.LoginRequest;
import com.ospaulos.vupth.integrations.utils.TestUserUtils;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests — <b>sessoes simultaneas e a corrida de refresh</b> (2026-09-06).
 *
 * <p>Os dois defeitos que estes testes travam sao invisiveis do lado de fora: o app so consegue
 * dizer <i>"sessao expirada"</i>, e quem olha o backend ve um 401 legitimo.</p>
 *
 * <ol>
 *   <li><b>Uma sessao por conta.</b> {@code createRefreshToken} comecava apagando TODOS os tokens do
 *       usuario, e o login passa por ali — entrar num aparelho derrubava o outro. Aqui isso importa
 *       mais que na media dos produtos: os papeis se acumulam, entao a mesma pessoa usa o Client e o
 *       Partner, e um app derrubava o outro a cada troca.</li>
 *   <li><b>A corrida de refresh.</b> O app dispara varios refresh no mesmo instante (o log de PROD
 *       mostrou quatro). Com rotacao, so o primeiro pode ganhar; sem a janela de graca os outros
 *       levam 401 e o usuario cai fora.</li>
 * </ol>
 */
@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = VupthApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MultiDeviceSessionIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final Faker faker = new Faker();

    private String email;
    private String password;

    @BeforeAll
    void setup() throws Exception {
        var user = TestUserUtils.registerAndLoginUser(mvc, mapper, faker);
        this.email = user.email();
        this.password = user.password();
    }

    /** Um login = um "aparelho": o par de tokens daquela sessao. */
    private record Sessao(String accessToken, String refreshToken) {}

    private Sessao login() throws Exception {
        MvcResult login = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn();
        JSONObject tokens = new JSONObject(login.getResponse().getContentAsString())
                .getJSONObject("tokens");
        return new Sessao(tokens.getString("access_token"), tokens.getString("refresh_token"));
    }

    private String loginAndGetRefreshToken() throws Exception {
        return login().refreshToken();
    }

    private MvcResult refresh(String refreshToken) throws Exception {
        return mvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refresh_token\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    @Test
    @Order(10)
    @DisplayName("logar no segundo aparelho NAO derruba a sessao do primeiro")
    void secondLoginDoesNotKillTheFirstSession() throws Exception {
        String aparelhoA = loginAndGetRefreshToken();
        String aparelhoB = loginAndGetRefreshToken();

        assertThat(aparelhoA).isNotEqualTo(aparelhoB);

        // O aparelho A nao tocou em nada desde que B entrou — a sessao dele tem de continuar viva.
        MvcResult respostaA = refresh(aparelhoA);
        assertThat(respostaA.getResponse().getStatus())
                .as("entrar no Partner nao pode deslogar o Client da mesma pessoa")
                .isEqualTo(200);

        MvcResult respostaB = refresh(aparelhoB);
        assertThat(respostaB.getResponse().getStatus())
                .as("e o aparelho que entrou por ultimo tambem segue valendo")
                .isEqualTo(200);
    }

    @Test
    @Order(20)
    @DisplayName("dois refresh com o MESMO token: o segundo recebe o sucessor, nao 401")
    void concurrentRefreshIsAbsorbedByTheGraceWindow() throws Exception {
        String token = loginAndGetRefreshToken();

        MvcResult primeira = refresh(token);
        assertThat(primeira.getResponse().getStatus()).isEqualTo(200);
        String sucessor = new JSONObject(primeira.getResponse().getContentAsString())
                .getString("refresh_token");

        // A segunda chamada da corrida chega com o token que a primeira acabou de revogar.
        MvcResult segunda = refresh(token);
        assertThat(segunda.getResponse().getStatus())
                .as("a corrida nao pode deslogar o usuario")
                .isEqualTo(200);

        String recebido = new JSONObject(segunda.getResponse().getContentAsString())
                .getString("refresh_token");
        assertThat(recebido)
                .as("as duas chamadas convergem para o MESMO par — nao para dois")
                .isEqualTo(sucessor);
    }

    @Test
    @Order(30)
    @DisplayName("o token entregue pela janela de graca continua servindo para rotacionar")
    void theSuccessorStillWorksAfterTheGraceWindow() throws Exception {
        String token = loginAndGetRefreshToken();

        String sucessor = new JSONObject(refresh(token).getResponse().getContentAsString())
                .getString("refresh_token");

        MvcResult proxima = refresh(sucessor);
        assertThat(proxima.getResponse().getStatus())
                .as("a sessao segue rotacionando normalmente depois da corrida")
                .isEqualTo(200);
    }

    @Test
    @Order(35)
    @DisplayName("logout com token JA ROTACIONADO tambem encerra a sessao (nao vira no-op)")
    void logoutWithStaleTokenStillEndsTheSession() throws Exception {
        Sessao aparelho = login();

        // O app rotacionou e, logo depois, mandou sair com o token ANTIGO — o caso que a corrida de
        // refresh produz sozinha. Antes disso ser tratado, o logout revogava "por token" numa linha
        // ja revogada: nao fazia nada, e o sucessor seguia vivo. O usuario pedia para sair e nao saia.
        String sucessor = new JSONObject(refresh(aparelho.refreshToken()).getResponse().getContentAsString())
                .getString("refresh_token");

        mvc.perform(post("/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + aparelho.accessToken())
                        .content("{\"refresh_token\":\"" + aparelho.refreshToken() + "\"}"))
                .andExpect(status().is2xxSuccessful());

        assertThat(refresh(sucessor).getResponse().getStatus())
                .as("o sucessor cai junto — logout encerra a SESSAO, nao um token")
                .isEqualTo(401);
        assertThat(refresh(aparelho.refreshToken()).getResponse().getStatus())
                .as("e o velho tambem nao ressuscita pela janela de graca")
                .isEqualTo(401);
    }

    @Test
    @Order(40)
    @DisplayName("logout derruba SO a sessao daquele aparelho")
    void logoutOnlyEndsThatDevice() throws Exception {
        Sessao aparelhoA = login();
        String aparelhoB = loginAndGetRefreshToken();

        // O logout e endpoint autenticado: vai o access token do aparelho que esta saindo.
        mvc.perform(post("/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + aparelhoA.accessToken())
                        .content("{\"refresh_token\":\"" + aparelhoA.refreshToken() + "\"}"))
                .andExpect(status().is2xxSuccessful());

        assertThat(refresh(aparelhoA.refreshToken()).getResponse().getStatus())
                .as("o aparelho que saiu perde a sessao — e sem sucessor, a janela de graca nao vale")
                .isEqualTo(401);
        assertThat(refresh(aparelhoB).getResponse().getStatus())
                .as("o outro aparelho continua logado")
                .isEqualTo(200);
    }

    private int me(String accessToken) throws Exception {
        return mvc.perform(get("/profile/me").header("Authorization", "Bearer " + accessToken)).andReturn().getResponse().getStatus();
    }

    @Test
    @Order(50)
    @DisplayName("DEC-419: saiu, o token de acesso da 401 na hora, tambem o de antes da renovacao; o outro aparelho segue")
    void logoutRefusesTheAccessTokenAtOnce() throws Exception {
        Sessao saindo = login();
        Sessao outro = login();
        JSONObject renovada = new JSONObject(refresh(saindo.refreshToken()).getResponse().getContentAsString());
        String acessoNovo = renovada.getString("access_token");

        assertThat(me(saindo.accessToken())).as("renovar nao derruba o acesso anterior da mesma sessao").isEqualTo(200);
        assertThat(me(acessoNovo)).isEqualTo(200);

        mvc.perform(post("/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + acessoNovo)
                        .content("{\"refresh_token\":\"" + renovada.getString("refresh_token") + "\"}"))
                .andExpect(status().isNoContent());

        assertThat(me(acessoNovo)).isEqualTo(401);
        assertThat(me(saindo.accessToken())).isEqualTo(401);
        assertThat(me(outro.accessToken())).as("so o aparelho que saiu").isEqualTo(200);
    }

    @Test
    @Order(60)
    @DisplayName("DEC-419: os apps publicados saem sem corpo (Partner) ou com 'null' (Client): a sessao acaba do mesmo jeito")
    void logoutWithoutBodyEndsTheSession() throws Exception {
        Sessao semCorpo = login();
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + semCorpo.accessToken()))
                .andExpect(status().isNoContent());
        assertThat(me(semCorpo.accessToken())).isEqualTo(401);
        assertThat(refresh(semCorpo.refreshToken()).getResponse().getStatus()).isEqualTo(401);

        Sessao corpoNulo = login();
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + corpoNulo.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content("null"))
                .andExpect(status().isNoContent());
        assertThat(me(corpoNulo.accessToken())).isEqualTo(401);
        assertThat(refresh(corpoNulo.refreshToken()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @Order(70)
    @DisplayName("trocar a senha nao muda o token de acesso dos outros aparelhos; quem ja tinha saido continua recusado")
    void passwordChangeKeepsTheOldBehavior() throws Exception {
        Sessao saiu = login();
        Sessao renovou = login();
        Sessao trocou = login();
        mvc.perform(post("/auth/logout").header("Authorization", "Bearer " + saiu.accessToken())).andExpect(status().isNoContent());
        String renovado = new JSONObject(refresh(renovou.refreshToken()).getResponse().getContentAsString()).getString("refresh_token");

        String nova = "Nova@" + password;
        mvc.perform(patch("/profile/update-password/me").header("Authorization", "Bearer " + trocou.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"current_password\":" + JSONObject.quote(password) + ",\"password\":" + JSONObject.quote(nova) + "}"))
                .andExpect(status().isOk());
        password = nova;

        assertThat(me(renovou.accessToken())).as("ate vencer, como antes da DEC-419").isEqualTo(200);
        assertThat(refresh(renovado).getResponse().getStatus()).as("a renovacao cai, como antes").isEqualTo(401);
        assertThat(me(saiu.accessToken())).as("quem saiu nao volta").isEqualTo(401);
    }

    @Test
    @Order(95)
    @DisplayName("refresh trocado e reapresentado depois da folga: 401, sinal de reuso; o sucessor segue valendo")
    void reuseAfterTheGraceWindowIsRefused() throws Exception {
        String old = loginAndGetRefreshToken();
        MvcResult rotated = refresh(old);
        assertThat(rotated.getResponse().getStatus()).isEqualTo(200);
        String next = new JSONObject(rotated.getResponse().getContentAsString()).getString("refresh_token");

        assertThat(jdbc.update("UPDATE refresh_token SET revoked_at = revoked_at - interval '1 hour' WHERE token = ?", old)).isEqualTo(1);

        assertThat(refresh(old).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(next).getResponse().getStatus()).isEqualTo(200);
    }
}
