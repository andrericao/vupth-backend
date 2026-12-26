package com.ospaulos.vupth.domain.feature;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ospaulos.vupth.api.feature.dto.AppFeatureArticleResponse;
import com.ospaulos.vupth.api.feature.dto.AppFeatureHistoryResponse;
import com.ospaulos.vupth.api.feature.dto.AppFeatureResponse;
import com.ospaulos.vupth.api.feature.dto.AppFeatureUpdateRequest;
import com.ospaulos.vupth.domain.admin.exception.AdminTotpException;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.model.valueObject.RoleType;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * recursos-infraestrutura (Andre, 06/11): a verdade das chaves do app. Na duvida, desligada: chave desconhecida, conta que nao existe,
 * dependencia desligada. A regra, nesta ordem: a chave esta ligada; a dependencia vale para a conta; a conta esta na lista, ou passa
 * no perfil, na regiao e na porcentagem. A porcentagem usa um sorteio fixo por chave e conta: a mesma conta sempre cai no mesmo lado.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppFeatureService {

    public static final String ASAAS_SPLIT = "asaas_split";
    public static final String PROFESSIONAL_PAYS_FEE = "profissional_paga_taxa";
    /**
     * asaas-um-botao-so (DEC-331): as duas seguem o botao do Asaas (Configuracoes, {@link PaymentGatewayService#connected()}): ligado,
     * o Asaas divide a cobranca e o profissional paga a taxa; desligado, nada disso. Sairam de Recursos: a regra gravada nao vale mais,
     * a lista do Painel nao as mostra e mudar da 404. Quem le a chave ({@link #isEnabled}) segue igual.
     */
    public static final java.util.Set<String> FOLLOW_ASAAS = java.util.Set.of(ASAAS_SPLIT, PROFESSIONAL_PAYS_FEE);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ospaulos.vupth.domain.payment.service.PaymentGatewayService gateway;

    /** DEC-413: o botao ligado e a conta de recebimento desta pessoa ativa. */
    private boolean asaasOn(UUID userId) {
        return gateway != null && gateway.activeFor(userId);
    }

    /** encaixe-diluido (DEC-190): desligada, nenhum endpoint do encaixe funciona. */
    public static final String FIT_IN = "encaixe";

    /** deixar-agindo (DEC-539): desligada para o profissional, o servico nao recebe tempo de aplicacao e nada muda. */
    public static final String PROCESSING = "deixar_agindo";

    /**
     * estado-do-codigo-de-inicio (DEC-375): vem em {@code GET /features/me} quando a obrigatoriedade esta ligada; sem ela, o app nao
     * mostra codigo nem modal. Segue a configuracao {@code vupth.start-code.required} (so o Andre liga, DEC-368): nao e uma chave de
     * Recursos, entao nao aparece no Painel.
     */
    public static final String START_CODE = "codigo_de_inicio";

    @org.springframework.beans.factory.annotation.Value("${vupth.start-code.required:false}")
    private boolean startCodeRequired;

    private final AppFeatureRepository features;
    private final AppFeatureHistoryRepository history;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final com.ospaulos.vupth.domain.admin.service.AdminTotpService totp;

    /** A chave vale para a conta? */
    @Transactional(readOnly = true)
    public boolean isEnabled(String key, UUID userId) {
        return enabledFor(userId).contains(key);
    }

    /** As chaves ligadas para a conta; a que nao vem aqui esta desligada. */
    @Transactional(readOnly = true)
    public List<String> enabledFor(UUID userId) {
        BaseUser user = users.findById(userId).orElse(null);
        if (user == null) {
            return List.of();
        }
        Map<String, AppFeature> all = features.findAll().stream().collect(Collectors.toMap(AppFeature::getKey, Function.identity()));
        java.util.stream.Stream<String> ruled = all.values().stream()
                .filter(f -> !FOLLOW_ASAAS.contains(f.getKey()) && appliesTo(f, all, user)).map(AppFeature::getKey);
        java.util.stream.Stream<String> asaas = asaasOn(userId) ? FOLLOW_ASAAS.stream() : java.util.stream.Stream.empty();
        java.util.stream.Stream<String> startCode = startCodeRequired ? java.util.stream.Stream.of(START_CODE) : java.util.stream.Stream.empty();
        return java.util.stream.Stream.of(ruled, asaas, startCode).flatMap(Function.identity()).sorted().toList();
    }

    @Transactional(readOnly = true)
    public List<AppFeatureResponse> list() {
        return features.findAll().stream().filter(f -> !FOLLOW_ASAAS.contains(f.getKey()))
                .sorted(Comparator.comparing(AppFeature::getKey)).map(AppFeatureResponse::of).toList();
    }

    /**
     * Troca a regra da chave e grava quem, quando, o motivo e o valor anterior. Toda mudanca confere o segundo fator no proprio pedido:
     * sem codigo, 403; codigo errado, 401 e conta para a trava (por isso a falha nao desfaz a transacao).
     */
    @Transactional(noRollbackFor = AdminTotpException.class)
    public AppFeatureResponse update(String key, AppFeatureUpdateRequest request, UUID adminId) {
        AppFeature feature = load(key);
        if (request.totp() == null || request.totp().isBlank()) {
            throw new AdminTotpException(org.springframework.http.HttpStatus.FORBIDDEN, "ADMIN_TOTP_CODE_REQUIRED",
                    "Mudar uma chave exige o código do segundo fator.");
        }
        totp.verify(adminId, request.totp());
        String previous = json(AppFeatureResponse.of(feature));
        OffsetDateTime now = OffsetDateTime.now();
        feature.apply(request.enabled(), request.percent(), request.profiles().stream().distinct().toList(),
                request.regions().stream().map(String::trim).distinct().toList(),
                request.accounts().stream().map(UUID::toString).distinct().toList(), adminId, now);
        features.save(feature);
        AppFeatureResponse response = AppFeatureResponse.of(feature);
        history.save(new AppFeatureHistory(key, adminId, now, request.reason().trim(), previous, json(response)));
        log.info("[Feature] admin={} mudou chave={} ligada={} percent={}", adminId, key, feature.isEnabled(), feature.getPercent());
        return response;
    }

    @Transactional(readOnly = true)
    public List<AppFeatureHistoryResponse> history(String key) {
        load(key);
        return history.findByFeatureKeyOrderByChangedAtDesc(key).stream()
                .map(h -> new AppFeatureHistoryResponse(h.getChangedBy(), h.getChangedAt(), h.getReason(), h.isSecondFactor(),
                        h.getPreviousValue(), h.getNewValue()))
                .toList();
    }

    /**
     * artigo-do-recurso-no-suporte: os artigos visiveis, para o site e os apps, sem login. A visibilidade sai da regra da chave, entao
     * muda junto com ela, na mesma transacao: nao ha um segundo registro para ficar para tras.
     */
    @Transactional(readOnly = true)
    public List<AppFeatureArticleResponse> articles() {
        Map<String, AppFeature> all = features.findAll().stream().collect(Collectors.toMap(AppFeature::getKey, Function.identity()));
        boolean asaas = gateway != null && gateway.connected();
        return all.values().stream()
                .filter(f -> f.getArticlePath() != null
                        && (FOLLOW_ASAAS.contains(f.getKey()) ? asaas : reachesSomeone(f, all)))
                .sorted(Comparator.comparing(AppFeature::getKey))
                .map(f -> new AppFeatureArticleResponse(f.getKey(), f.getArticlePath(),
                        FOLLOW_ASAAS.contains(f.getKey()) ? List.of("PROFESSIONAL") : f.profileList(),
                        FOLLOW_ASAAS.contains(f.getKey()) || reachesEveryone(f, all) ? "ALL" : "PARTIAL"))
                .toList();
    }

    /** Ligada para alguem: por porcentagem ou lista de contas, com a dependencia valendo tambem. */
    private static boolean reachesSomeone(AppFeature f, Map<String, AppFeature> all) {
        AppFeature parent = f.getDependsOn() == null ? null : all.get(f.getDependsOn());
        return f.isEnabled() && (f.getPercent() > 0 || !f.accountList().isEmpty())
                && (f.getDependsOn() == null || parent != null && reachesSomeone(parent, all));
    }

    /** Ligada para todos do perfil dela: 100%, sem regiao, e a dependencia tambem. */
    private static boolean reachesEveryone(AppFeature f, Map<String, AppFeature> all) {
        AppFeature parent = f.getDependsOn() == null ? null : all.get(f.getDependsOn());
        return f.isEnabled() && f.getPercent() == 100 && f.regionList().isEmpty()
                && (f.getDependsOn() == null || parent != null && reachesEveryone(parent, all));
    }

    private static boolean appliesTo(AppFeature f, Map<String, AppFeature> all, BaseUser user) {
        if (!f.isEnabled()) {
            return false;
        }
        if (f.getDependsOn() != null) {
            AppFeature parent = all.get(f.getDependsOn());
            if (parent == null || !appliesTo(parent, all, user)) {
                return false;
            }
        }
        if (f.accountList().contains(user.getId().toString())) {
            return true;
        }
        return matchesProfile(f, user) && matchesRegion(f, user) && bucket(f.getKey(), user.getId()) < f.getPercent();
    }

    private static boolean matchesProfile(AppFeature f, BaseUser user) {
        List<String> profiles = f.profileList();
        return profiles.isEmpty()
                || profiles.contains("CLIENT") && user.hasRole(RoleType.CLIENT)
                || profiles.contains("PROFESSIONAL") && user.hasRole(RoleType.PROFESSIONAL)
                || profiles.contains("ESTABLISHMENT") && user.hasRole(RoleType.OWNER);
    }

    /** Regiao: a UF ou a cidade do endereco principal. Sem endereco, fica de fora de chave com regiao. */
    private static boolean matchesRegion(AppFeature f, BaseUser user) {
        List<String> regions = f.regionList();
        if (regions.isEmpty()) {
            return true;
        }
        // getMainAddress lanca excecao quando nao ha endereco
        var main = user.getAddress().stream().filter(a -> Boolean.TRUE.equals(a.getIsMain())).findFirst().orElse(null);
        if (main == null || main.getAddress() == null) {
            return false;
        }
        String state = main.getAddress().getState();
        String city = main.getAddress().getCity();
        return regions.stream().anyMatch(r -> r.equalsIgnoreCase(state) || r.equalsIgnoreCase(city));
    }

    /** De 0 a 99, sempre o mesmo para a mesma chave e conta. */
    static int bucket(String key, UUID userId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((key + ":" + userId).getBytes(StandardCharsets.UTF_8));
            int value = ((hash[0] & 0xff) << 24) | ((hash[1] & 0xff) << 16) | ((hash[2] & 0xff) << 8) | (hash[3] & 0xff);
            return Math.floorMod(value, 100);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private AppFeature load(String key) {
        if (FOLLOW_ASAAS.contains(key)) {
            throw new AppFeatureNotFoundException(key); // DEC-331: saiu de Recursos; segue o botao do Asaas
        }
        return features.findById(key).orElseThrow(() -> new AppFeatureNotFoundException(key));
    }

    private String json(AppFeatureResponse value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
