package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException;
import com.ospaulos.vupth.infrastructure.mail.EmailDeliveryException;
import com.ospaulos.vupth.infrastructure.mail.EmailSender;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * contestar-nao-recebi (DEC-304): o formulario do cliente vira e-mail ao VUPTH, com o comprovante opcional. O destino e o do
 * suporte ({@code SUPPORT_INBOX_EMAIL}). Sem destino ou com o envio falhando, o pedido falha em vez de sumir calado.
 */
@Slf4j
@Component
public class NotReceivedContestMail {

    private final EmailSender emailSender;
    private final String inbox;

    public NotReceivedContestMail(EmailSender emailSender, @Value("${vupth.support.inbox-email:}") String inbox) {
        this.emailSender = emailSender;
        this.inbox = inbox == null ? "" : inbox.trim();
    }

    /** O tipo sai do conteudo do arquivo, nunca do nome ou do cabecalho que o app mandou. */
    static EmailSender.Attachment attachment(byte[] file) {
        if (file == null || file.length == 0) {
            return null;
        }
        if (starts(file, 0xFF, 0xD8, 0xFF)) {
            return new EmailSender.Attachment("comprovante.jpg", "image/jpeg", file);
        }
        if (starts(file, 0x89, 'P', 'N', 'G')) {
            return new EmailSender.Attachment("comprovante.png", "image/png", file);
        }
        if (starts(file, '%', 'P', 'D', 'F')) {
            return new EmailSender.Attachment("comprovante.pdf", "application/pdf", file);
        }
        throw new InvalidReceiptException();
    }

    private static boolean starts(byte[] file, int... magic) {
        if (file.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if ((file[i] & 0xFF) != magic[i]) {
                return false;
            }
        }
        return true;
    }

    void send(Attendance attendance, String clientEmail, BigDecimal amount, String reason, byte[] file) {
        EmailSender.Attachment receipt = attachment(file);
        if (inbox.isEmpty()) {
            log.error("[Payment] SUPPORT_INBOX_EMAIL vazia — contestacao do atendimento {} nao encaminhada", attendance.getId());
            throw new EmailDeliveryException("SUPPORT_INBOX_EMAIL não configurada", null);
        }
        String body = "O cliente diz que pagou e o pagamento consta como não recebido.\n\n"
                + "Responder para: " + clientEmail + "\n"
                + "Atendimento: " + attendance.getId() + "\n"
                + "Loja: " + attendance.getEstablishment().getName() + "\n"
                + "Profissional: " + attendance.getProfessional().getName() + "\n"
                + "Valor: R$ " + amount + "\n"
                + "Terminado em: " + attendance.getEndTime() + "\n"
                + "Comprovante: " + (receipt == null ? "não enviado" : "em anexo") + "\n\n"
                + (reason == null ? "(sem mensagem)" : reason);
        emailSender.sendWithAttachment(inbox, "[VUPTH] pagamento contestado: não recebido", body, receipt);
    }
}
