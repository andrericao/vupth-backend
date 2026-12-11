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

    /**
     * Emenda da DEC-304 (09/12): vale qualquer anexo que o e-mail aceita, ate {@value #MAX_BYTES} bytes (10 MB: em base64 fica
     * abaixo do teto de mensagem do provedor). So os executaveis, que o provedor bloqueia, sao recusados (pela extensao e pelo
     * comeco do arquivo).
     */
    static final int MAX_BYTES = 10 * 1024 * 1024;

    static final java.util.Set<String> BLOCKED = java.util.Set.of(
            "exe", "bat", "cmd", "com", "cpl", "dll", "msi", "msp", "scr", "pif", "lnk", "reg", "hta", "vb", "vbs", "vbe",
            "js", "jse", "ws", "wsf", "wsh", "ps1", "psm1", "sh", "jar", "apk", "app", "dmg", "bin", "run", "class", "sys", "drv");

    static EmailSender.Attachment attachment(byte[] file, String originalName, String contentType) {
        if (file == null || file.length == 0) {
            return null;
        }
        if (file.length > MAX_BYTES) {
            throw new InvalidReceiptException();
        }
        String name = safeName(originalName);
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        boolean executable = BLOCKED.contains(ext)
                || starts(file, 'M', 'Z')                       // Windows
                || starts(file, 0x7F, 'E', 'L', 'F')            // Linux
                || starts(file, 0xCA, 0xFE, 0xBA, 0xBE)         // Java / Mach-O
                || starts(file, 0xCF, 0xFA, 0xED, 0xFE)         // Mach-O 64
                || starts(file, '#', '!');                       // script
        if (executable) {
            throw new InvalidReceiptException();
        }
        String type = contentType == null || contentType.isBlank() || contentType.length() > 100
                ? "application/octet-stream" : contentType.trim();
        return new EmailSender.Attachment(name, type, file);
    }

    /** O nome que vai no e-mail: sem pasta e sem caractere de controle; vazio vira "comprovante". */
    static String safeName(String originalName) {
        String n = originalName == null ? "" : originalName.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>|:*?]", "").trim();
        if (n.isEmpty() || n.startsWith(".")) {
            n = "comprovante" + n;
        }
        return n.length() > 120 ? n.substring(n.length() - 120) : n;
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

    void send(Attendance attendance, String clientEmail, BigDecimal amount, String reason, byte[] file, String fileName,
              String contentType) {
        EmailSender.Attachment receipt = attachment(file, fileName, contentType);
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
