package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.payment.exception.InvalidReceiptException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Emenda da DEC-304: qualquer anexo que o e-mail aceita, ate 10 MB; executavel, nao. */
class NotReceivedContestMailTest {

    @Test
    @DisplayName("aceita foto, PDF, planilha e arquivo sem tipo; guarda o nome sem a pasta")
    void acceptsCommonFiles() {
        var pdf = NotReceivedContestMail.attachment("%PDF-1.4".getBytes(), "../../Comprovante.pdf", "application/pdf");
        assertThat(pdf.fileName()).isEqualTo("Comprovante.pdf");
        assertThat(pdf.contentType()).isEqualTo("application/pdf");
        var any = NotReceivedContestMail.attachment("a;b".getBytes(), "extrato.csv", null);
        assertThat(any.contentType()).isEqualTo("application/octet-stream");
        assertThat(NotReceivedContestMail.attachment("x".getBytes(), null, "text/plain").fileName()).isEqualTo("comprovante");
        assertThat(NotReceivedContestMail.attachment(new byte[0], "a.pdf", null)).isNull();
    }

    @Test
    @DisplayName("recusa executavel pela extensao ou pelo comeco do arquivo, e o que passa de 10 MB")
    void refusesExecutablesAndBigFiles() {
        assertThatThrownBy(() -> NotReceivedContestMail.attachment("abc".getBytes(), "foto.EXE", null))
                .isInstanceOf(InvalidReceiptException.class);
        assertThatThrownBy(() -> NotReceivedContestMail.attachment("MZ\u0090".getBytes(), "foto.jpg", "image/jpeg"))
                .isInstanceOf(InvalidReceiptException.class);
        assertThatThrownBy(() -> NotReceivedContestMail.attachment("#!/bin/sh".getBytes(), "nota.txt", null))
                .isInstanceOf(InvalidReceiptException.class);
        assertThatThrownBy(() -> NotReceivedContestMail.attachment(new byte[NotReceivedContestMail.MAX_BYTES + 1], "a.pdf", null))
                .isInstanceOf(InvalidReceiptException.class);
    }
}
