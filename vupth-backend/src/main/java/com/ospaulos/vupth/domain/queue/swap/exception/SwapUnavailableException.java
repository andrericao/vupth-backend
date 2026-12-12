package com.ospaulos.vupth.domain.queue.swap.exception;

/**
 * ciclo-do-pedido-de-troca (DEC-282): o pedido de troca (oferta aberta ou proposta direta) ja foi encerrado
 * (aceito, cancelado, quem pediu saiu da fila ou comecou a ser atendido, a fila ou a loja fechou, venceu o
 * prazo). Tocar num aviso antigo leva a este erro.
 *
 * Mapeada para HTTP 409 com code SWAP_UNAVAILABLE.
 */
public class SwapUnavailableException extends RuntimeException {

    public static final String MESSAGE = "Este pedido não está mais disponível.";

    public SwapUnavailableException() {
        super(MESSAGE);
    }
}
