package com.ospaulos.vupth.domain.referral.service;

import com.ospaulos.vupth.api.referral.dto.AdminReferralPaidResponse;
import com.ospaulos.vupth.infrastructure.asaas.AsaasClient;
import com.ospaulos.vupth.infrastructure.asaas.AsaasException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * O repasse automatico da bonificacao (DEC-132, DEC-488): transferencia Pix do Asaas para a chave do beneficiario. DESLIGADO por padrao
 * (409 PAYOUT_AUTO_DISABLED); so liga com {@code vupth.asaas.payout-auto=true}, e so no sandbox. O manual segue intacto.
 *
 * <p>Sem {@code @Transactional} de proposito: o pago e gravado e confirmado no banco ANTES de o Pix sair. Assim dois toques juntos nao
 * pagam duas vezes (o segundo nao acha nada a pagar), e uma queda no meio nunca deixa um Pix enviado como "a pagar".
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoPayoutService {

    private final AdminReferralService referrals;
    private final ProfessionalPaymentService payments;

    @Value("${vupth.asaas.payout-auto:false}")
    private boolean payoutAuto;

    @Autowired(required = false)
    private AsaasClient asaasClient;

    public record AutoPaid(AdminReferralPaidResponse paid, String transferId, BigDecimal amount) {}

    /** Paga o que a pessoa ganhou na campanha ate a semana fechada (DEC-404); o da semana corrente fica para a proxima quarta. */
    public AutoPaid pay(UUID adminId, UUID campaignId, UUID userId) {
        if (!payoutAuto || asaasClient == null) {
            throw new AsaasException(HttpStatus.CONFLICT, "PAYOUT_AUTO_DISABLED",
                    "O repasse automático está desligado: pague pelo Pix e marque como pago.");
        }
        AdminReferralService.AutoPayout payout = referrals.startAutoPayout(adminId, campaignId, userId,
                AdminReferralService.closedWeekEnd(OffsetDateTime.now()));
        String transferId;
        try {
            // o historico e imutavel: o id do pagamento vai na descricao do Pix, e e por ele que se confere no Asaas
            transferId = asaasClient.transferPix(payout.amount(), payout.pixKey(), payout.pixKeyType(),
                    "VUPTH bonificacao " + payout.paymentId());
        } catch (AsaasException e) {
            if (e.isNotDone()) {
                payments.reverse(adminId, payout.paymentId(), "O Asaas recusou o repasse automático");
                throw e;
            }
            throw unknown(payout, e);
        } catch (RuntimeException e) {
            throw unknown(payout, e);
        }
        log.info("[Referral] admin={} repasse automatico campaign={} user={} valor={} pagamento={} transferencia={}", adminId, campaignId,
                userId, payout.amount(), payout.paymentId(), transferId);
        return new AutoPaid(payout.paid(), transferId, payout.amount());
    }

    /** O Pix pode ter saido: segue como pago (nao se paga de novo) e o ADMIN confere no Asaas; se nao saiu, estorna o pagamento. */
    private static AsaasException unknown(AdminReferralService.AutoPayout payout, RuntimeException e) {
        log.error("[Referral] repasse automatico sem resposta do Asaas: conferir la o pagamento {} (R$ {}): {}", payout.paymentId(),
                payout.amount(), e.getMessage());
        return new AsaasException(HttpStatus.BAD_GATEWAY, "PAYOUT_UNCONFIRMED", "O Asaas não confirmou o Pix. O pagamento ficou marcado "
                + "como pago: confira no Asaas e, se o Pix não saiu, estorne este pagamento.");
    }
}
