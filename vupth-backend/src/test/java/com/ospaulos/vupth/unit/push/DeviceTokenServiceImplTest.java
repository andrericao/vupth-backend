package com.ospaulos.vupth.unit.push;

import com.ospaulos.vupth.domain.notification.model.DeviceToken;
import com.ospaulos.vupth.domain.notification.repository.DeviceTokenRepository;
import com.ospaulos.vupth.domain.notification.service.impl.DeviceTokenServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** BAK-1 push-quase-a-vez-nao-chega: um token = um aparelho = um dono; o ultimo login fica com ele. */
class DeviceTokenServiceImplTest {

    private final DeviceTokenRepository repo = Mockito.mock(DeviceTokenRepository.class);
    private final DeviceTokenServiceImpl service = new DeviceTokenServiceImpl(repo);

    @Test
    @DisplayName("token novo: grava para o usuario")
    void registerNew() {
        UUID user = UUID.randomUUID();
        when(repo.findByToken("t")).thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        DeviceToken saved = service.register(user, "t", "android");
        assertThat(saved.getUserId()).isEqualTo(user);
    }

    @Test
    @DisplayName("token de outro usuario: passa para quem registrou agora (o anterior fica sem aparelho)")
    void registerMovesOwner() {
        UUID old = UUID.randomUUID(), now = UUID.randomUUID();
        DeviceToken existing = new DeviceToken(old, "t", "android");
        when(repo.findByToken("t")).thenReturn(Optional.of(existing));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        assertThat(service.register(now, "t", "ios").getUserId()).isEqualTo(now);
        assertThat(existing.getPlatform()).isEqualTo("ios");
    }

    @Test
    @DisplayName("remover token de outro usuario e ignorado; o proprio e apagado")
    void remove() {
        UUID owner = UUID.randomUUID();
        DeviceToken existing = new DeviceToken(owner, "t", "android");
        when(repo.findByToken("t")).thenReturn(Optional.of(existing));
        service.remove("t", UUID.randomUUID());
        verify(repo, never()).delete(any());
        service.remove("t", owner);
        verify(repo).delete(existing);
    }
}
