package com.ospaulos.vupth.domain.attendance;

import com.ospaulos.vupth.domain.attendance.exception.SelfBookingException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** sem-agendar-consigo-mesmo: a guarda usada na fila, na intencao, no pedido de corte e no encaixe. */
class SelfBookingExceptionTest {

    @Test
    void sameIdIsRejected() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> SelfBookingException.rejectIfSame(id, UUID.fromString(id.toString())))
                .isInstanceOf(SelfBookingException.class)
                .hasMessageContaining("com você mesmo");
    }

    @Test
    void otherIdOrGuestPasses() {
        assertThatCode(() -> SelfBookingException.rejectIfSame(UUID.randomUUID(), UUID.randomUUID())).doesNotThrowAnyException();
        assertThatCode(() -> SelfBookingException.rejectIfSame(null, UUID.randomUUID())).doesNotThrowAnyException();
    }
}
