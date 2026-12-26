package com.ospaulos.vupth.api.payment.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Corpo opcional do PATCH /attendances/{id}/finish (pagamento-pix, adendo 1): a resposta do modal
 * "o pagamento foi efetuado?". {@code true} termina e marca PAID; {@code false} termina e guarda o "nao recebi"
 * (DEC-531); sem corpo, so termina.
 */
public record FinishAttendanceRequest(
        @JsonProperty("payment_received") Boolean paymentReceived,
        // DEC-85: como recebeu (PIX, CARTAO, DINHEIRO ou NOTA); opcional, so vale com payment_received = true
        @JsonProperty("payment_method") com.ospaulos.vupth.domain.payment.PaymentMethod paymentMethod,
        // DEC-127: o valor recebido, quando difere do valor com desconto; opcional
        @JsonProperty("received_amount") java.math.BigDecimal receivedAmount
) {
    public boolean received() {
        return Boolean.TRUE.equals(paymentReceived);
    }

    public boolean notReceived() {
        return Boolean.FALSE.equals(paymentReceived);
    }
}
