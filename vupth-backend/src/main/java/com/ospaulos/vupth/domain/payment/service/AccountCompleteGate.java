package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.payment.exception.AccountIncompleteException;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * virada-do-gateway (DEC-163/164) com a DEC-327: sem CPF nao abre so depois do prazo da propria pessoa (leitura dos termos + 7 dias,
 * com o Asaas REAL ligado). Antes disso (sem gateway, sandbox, sem leitura ou dentro do prazo) o profissional abre sem CPF.
 */
@Service
@RequiredArgsConstructor
public class AccountCompleteGate {

    private final CpfLock cpfLock;
    private final UserRepository users;

    @Transactional(readOnly = true)
    public void assertComplete(UUID professionalUserId) {
        if (!cpfLock.active() || professionalUserId == null) {
            return;
        }
        if (users.findById(professionalUserId).map(cpfLock::locked).orElse(false)) {
            throw new AccountIncompleteException();
        }
    }
}
