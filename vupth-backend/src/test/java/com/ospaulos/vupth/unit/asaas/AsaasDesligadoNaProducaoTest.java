package com.ospaulos.vupth.unit.asaas;

import com.ospaulos.vupth.domain.payment.service.PaymentAccountService;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.setting.AppSetting;
import com.ospaulos.vupth.domain.setting.AppSettingRepository;
import com.ospaulos.vupth.domain.setting.AppSettingService;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * asaas-desligado-na-producao (DEC-345): banco novo ou migrado sobe com o Asaas desligado, e so o Painel (o ADMIN, pelo
 * PUT /admin/settings/asaas-connection) o liga. Nenhuma migracao grava a chave, nenhuma variavel de ambiente a liga, e sem a
 * ASAAS_API_KEY nem a chave gravada liga.
 */
class AsaasDesligadoNaProducaoTest {

    private static final String KEY = "https://api.asaas.com/v3";

    private static List<Path> files(String root, String suffix) throws IOException {
        try (Stream<Path> s = Files.walk(Path.of(root))) {
            return s.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(suffix)).toList();
        }
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PaymentGatewayService gateway(AppSettingRepository repo, String apiKey) {
        return new PaymentGatewayService(new AsaasProperties(apiKey, KEY, ""), mock(AsaasClient.class),
                new AppSettingService(repo), mock(PaymentAccountService.class));
    }

    @Test
    @DisplayName("banco novo (sem a chave gravada): desligado, mesmo com a ASAAS_API_KEY de producao")
    void freshDatabaseStartsOff() {
        AppSettingRepository repo = mock(AppSettingRepository.class);
        when(repo.findById(AppSettingService.ASAAS_CONNECTED)).thenReturn(Optional.empty());
        assertThat(gateway(repo, "$aact_prod_key").connected()).isFalse();
    }

    @Test
    @DisplayName("sem a ASAAS_API_KEY, nem a chave gravada como ligada (banco copiado do staging) liga")
    void noKeyNeverConnects() {
        AppSettingRepository repo = mock(AppSettingRepository.class);
        when(repo.findById(AppSettingService.ASAAS_CONNECTED))
                .thenReturn(Optional.of(new AppSetting(AppSettingService.ASAAS_CONNECTED, "true", OffsetDateTime.now(), null)));
        assertThat(gateway(repo, "").connected()).isFalse();
    }

    @Test
    @DisplayName("nenhuma migracao nem arquivo de configuracao grava ou liga a conexao do Asaas")
    void noMigrationOrConfigTurnsItOn() throws IOException {
        List<Path> offenders = Stream.of(files("src/main/resources", ".yaml"), files("src/main/resources", ".yml"),
                        files("src/main/resources", ".sql"), files("src/main/resources", ".properties"), files("src/main/resources", ".xml"))
                .flatMap(List::stream)
                .filter(p -> read(p).contains(AppSettingService.ASAAS_CONNECTED))
                .toList();
        assertThat(offenders).as("arquivos que citam " + AppSettingService.ASAAS_CONNECTED).isEmpty();
    }

    @Test
    @DisplayName("no codigo, so o setConnected (chamado pelo PUT do Painel) grava a conexao; nada a liga ao subir")
    void onlyThePanelWrites() throws IOException {
        List<Path> writers = files("src/main/java", ".java").stream()
                .filter(p -> read(p).replaceAll("\\s+", "").contains("setFlag(AppSettingService.ASAAS_CONNECTED"))
                .toList();
        assertThat(writers).extracting(p -> p.getFileName().toString()).containsExactly("PaymentGatewayService.java");
        List<Path> callers = files("src/main/java", ".java").stream()
                .filter(p -> read(p).contains(".setConnected("))
                .toList();
        assertThat(callers).extracting(p -> p.getFileName().toString()).containsExactly("PaymentGatewayController.java");
        String controller = read(callers.get(0));
        assertThat(controller).contains("@PutMapping(\"/admin/settings/asaas-connection\")");
    }
}
