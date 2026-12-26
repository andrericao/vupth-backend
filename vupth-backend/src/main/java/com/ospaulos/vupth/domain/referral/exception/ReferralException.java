package com.ospaulos.vupth.domain.referral.exception;

import org.springframework.http.HttpStatus;

/**
 * Recusa da indicacao (BAK-9), com o status e o codigo que o app traduz:
 * <ul>
 *   <li>404 {@code REFERRAL_NOT_FOUND} — codigo que nao existe;</li>
 *   <li>409 {@code REFERRAL_ALREADY_SET} — o cliente ja foi indicado por outra pessoa (o primeiro vale);</li>
 *   <li>422 {@code REFERRAL_SELF} — o proprio codigo;</li>
 *   <li>403 {@code REFERRAL_NOT_FOR_YOU} — so profissional e dono tem codigo;</li>
 *   <li>404 {@code REFERRAL_NOTHING_TO_RELEASE} — no painel, nenhum premio travado para liberar;</li>
 *   <li>404 {@code REFERRAL_NOTHING_TO_PAY} — no painel, nada em aberto para a pessoa na campanha;</li>
 *   <li>409 {@code PAYOUT_AMOUNT_CHANGED} — no painel, o valor em aberto nao e mais o que a tela mostrou.</li>
 * </ul>
 */
public class ReferralException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    private ReferralException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ReferralException notFound() {
        return new ReferralException(HttpStatus.NOT_FOUND, "REFERRAL_NOT_FOUND", "Código de indicação não encontrado.");
    }

    public static ReferralException alreadySet() {
        return new ReferralException(HttpStatus.CONFLICT, "REFERRAL_ALREADY_SET", "Você já foi indicado por outra pessoa.");
    }

    public static ReferralException self() {
        return new ReferralException(HttpStatus.UNPROCESSABLE_ENTITY, "REFERRAL_SELF", "Este código é o seu.");
    }

    public static ReferralException notForYou() {
        return new ReferralException(HttpStatus.FORBIDDEN, "REFERRAL_NOT_FOR_YOU", "Usuário não encontrado para o link de indicação.");
    }

    public static ReferralException paymentNotFound() {
        return new ReferralException(org.springframework.http.HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Pagamento não encontrado.");
    }

    public static ReferralException alreadyReversed() {
        return new ReferralException(org.springframework.http.HttpStatus.CONFLICT, "PAYMENT_ALREADY_REVERSED",
                "Este pagamento já foi estornado.");
    }

    public static ReferralException nothingToPay() {
        return new ReferralException(HttpStatus.NOT_FOUND, "REFERRAL_NOTHING_TO_PAY", "Nada a pagar a esta pessoa nesta campanha.");
    }

    /** DEC-479: nada e gravado; o painel recarrega a lista e mostra o valor de agora. */
    public static ReferralException amountChanged() {
        return new ReferralException(HttpStatus.CONFLICT, "PAYOUT_AMOUNT_CHANGED",
                "O valor a pagar mudou. Atualize a lista e confira antes de marcar como pago.");
    }

    public static ReferralException nothingToRelease() {
        return new ReferralException(HttpStatus.NOT_FOUND, "REFERRAL_NOTHING_TO_RELEASE", "Nenhum prêmio travado para liberar nesta campanha.");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
