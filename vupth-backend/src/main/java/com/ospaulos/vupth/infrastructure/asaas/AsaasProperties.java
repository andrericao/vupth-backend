package com.ospaulos.vupth.infrastructure.asaas;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A conta do Asaas (testes-asaas-sandbox, fatia 1). So o SANDBOX: sem {@code ASAAS_API_KEY}, ou com uma URL que nao seja
 * de sandbox, o cliente fica desligado e nenhuma cobranca sai (a producao nunca cobra por aqui). O webhook so aceita o aviso
 * que traz o {@code ASAAS_WEBHOOK_TOKEN}.
 */
@Component
public class AsaasProperties {

    public static final String DEFAULT_SANDBOX_URL = "https://api-sandbox.asaas.com/v3";

    private final String apiKey;
    private final String baseUrl;
    private final String webhookToken;
    private final boolean realTest;

    public AsaasProperties(String apiKey, String baseUrl, String webhookToken) {
        this(apiKey, baseUrl, webhookToken, false, false);
    }

    /**
     * soltar-travas-do-asaas-real-na-dev (BAK-21, DEC-332): {@code ASAAS_REAL_TEST=true} solta o Asaas REAL para o teste acompanhado
     * do Andre, so no staging. A trava e uma lista do que pode, nao do que nao pode: so vale onde o proprio repositorio diz que pode
     * ({@code vupth.asaas.real-test-allowed=true}, que mora so no {@code application-staging.properties}). A producao nao precisa de
     * nenhuma variavel para ficar travada; sem o perfil staging a variavel e ignorada (e o log avisa).
     */
    @org.springframework.beans.factory.annotation.Autowired
    public AsaasProperties(@Value("${ASAAS_API_KEY:}") String apiKey,
                           @Value("${ASAAS_BASE_URL:" + DEFAULT_SANDBOX_URL + "}") String baseUrl,
                           @Value("${ASAAS_WEBHOOK_TOKEN:}") String webhookToken,
                           @Value("${ASAAS_REAL_TEST:false}") boolean realTest,
                           @Value("${vupth.asaas.real-test-allowed:false}") boolean allowedHere) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? DEFAULT_SANDBOX_URL : baseUrl.trim().replaceAll("/+$", "");
        this.webhookToken = webhookToken == null ? "" : webhookToken.trim();
        if (realTest && !allowedHere) {
            org.slf4j.LoggerFactory.getLogger(AsaasProperties.class).warn("[Asaas] ASAAS_REAL_TEST ignorada: fora do staging");
        }
        this.realTest = realTest && allowedHere;
    }

    /**
     * O cliente HTTP so liga com a chave presente e uma URL de sandbox: a producao fica desligada. Excecao: o teste real acompanhado
     * ({@link #realTest()}), so no staging.
     */
    public boolean clientEnabled() {
        return !apiKey.isEmpty() && (sandbox() || realTest);
    }

    /** BAK-21: o Asaas REAL esta solto para o teste acompanhado (so no staging). */
    public boolean realTest() {
        return realTest;
    }

    /** A chave esta configurada (sandbox ou real): a conexao PODE ligar; quem liga e a configuracao (asaas-sandbox-no-fluxo, DEC-119). */
    public boolean keyConfigured() {
        return !apiKey.isEmpty();
    }

    /** A URL e a do sandbox (o dinheiro nao e real). */
    public boolean sandbox() {
        return baseUrl.toLowerCase(java.util.Locale.ROOT).contains("sandbox");
    }

    /** SANDBOX ou REAL, pela URL. */
    public String mode() {
        return sandbox() ? "SANDBOX" : "REAL";
    }

    public boolean webhookEnabled() {
        return !webhookToken.isEmpty();
    }

    public String apiKey() {
        return apiKey;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String webhookToken() {
        return webhookToken;
    }
}
