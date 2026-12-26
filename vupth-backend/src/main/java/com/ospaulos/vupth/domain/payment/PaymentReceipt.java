package com.ospaulos.vupth.domain.payment;

import com.ospaulos.vupth.domain.attendance.model.Attendance;

/**
 * recebido-salvo-nao-recebi (DEC-531): um atendimento concluido conta como recebido, salvo quando o profissional (ou o dono) disse que
 * nao recebeu, ou quando o Pix pelo app ainda nao foi pago (DEC-386 e 478). A regra unica do saldo, do extrato, do relatorio, do
 * bloqueio do cliente e do lembrete. So para atendimentos {@code FINISHED}.
 */
public final class PaymentReceipt {

    private PaymentReceipt() {
    }

    public static boolean received(Attendance a) {
        PaymentStatus status = a.getEffectivePaymentStatus();
        if (status == null || status == PaymentStatus.PAID) {
            return true; // nulo: de antes do pagamento no app
        }
        return status.isOpen() && a.getPaymentNotReceivedAt() == null && !gatewayCharge(a);
    }

    /** O cliente deve: em aberto e nao recebido. O estornado nao e recebido nem devido. */
    public static boolean owedByClient(Attendance a) {
        PaymentStatus status = a.getEffectivePaymentStatus();
        return status != null && status.isOpen() && !received(a);
    }

    /** O pagamento e pelo app: em aberto, o dinheiro ainda nao caiu. A cobranca so nasce quando o cliente abre o pagamento. */
    private static boolean gatewayCharge(Attendance a) {
        return Boolean.TRUE.equals(a.getPaymentViaApp()) || a.getAsaasPaymentId() != null && !"DELETED".equals(a.getAsaasStatus());
    }
}
