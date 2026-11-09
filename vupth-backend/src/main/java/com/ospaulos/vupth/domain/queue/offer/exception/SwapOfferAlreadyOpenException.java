package com.ospaulos.vupth.domain.queue.offer.exception;

/**
 * Oferta aberta de troca de posicao (Client C13), um-pedido-de-troca-por-cliente (André, 08/11): o cliente
 * ja tem um pedido de troca OPEN e nao pode publicar outro ate o primeiro ser aceito, cancelado ou expirar.
 * Mapeada para HTTP 409 com code QUEUE_SWAP_OFFER_ALREADY_OPEN.
 */
public class SwapOfferAlreadyOpenException extends RuntimeException {
    public SwapOfferAlreadyOpenException() {
        super("Você já tem um pedido de troca em aberto. Cancele-o ou aguarde a resposta antes de pedir outro.");
    }
}
