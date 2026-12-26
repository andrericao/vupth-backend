package com.ospaulos.vupth.domain.client.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.payment.service.PaymentGatewayService;
import com.ospaulos.vupth.domain.user.Cpf;
import com.ospaulos.vupth.domain.user.exception.CpfInvalidException;
import com.ospaulos.vupth.api.user.exception.UserNotFoundException;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * cpf-do-cliente (DEC-520, 522 e 523): o CPF de quem usa o app como cliente. Opcional com o Asaas desligado; pendencia com ele ligado.
 * Cifrado no banco (o mesmo campo do profissional: e a mesma pessoa). O numero nunca volta na resposta, nem mascarado, e nunca vai a log.
 */
@Service
@RequiredArgsConstructor
public class ClientCpfService {

    private final UserRepository users;
    private final PaymentGatewayService gateway;

    /** {@code required}: o Asaas esta ligado agora. {@code informed}: ja ha CPF guardado. */
    public record State(@JsonProperty("required") boolean required, @JsonProperty("informed") boolean informed) {}

    @Transactional(readOnly = true)
    public State stateOf(UUID userId) {
        return new State(gateway.clientCpfRequired(), informed(load(userId)));
    }

    /** Guarda ou troca. Digitos que nao fecham, vazio ou nulo: {@link CpfInvalidException}. */
    @Transactional
    public State save(UUID userId, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new CpfInvalidException();
        }
        BaseUser user = load(userId);
        user.setCpf(Cpf.normalize(raw.trim()));
        users.save(user);
        return new State(gateway.clientCpfRequired(), true);
    }

    /**
     * Antes de o proprio cliente entrar na fila, agendar, solicitar ou pedir encaixe. Quem o profissional adiciona nunca passa por
     * aqui (DEC-523). Desligado, nem consulta o banco.
     */
    @Transactional(readOnly = true)
    public void assertInformed(UUID userId) {
        if (gateway.clientCpfRequired() && !informed(load(userId))) {
            throw new com.ospaulos.vupth.domain.client.exception.ClientCpfRequiredException();
        }
    }

    private BaseUser load(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
    }

    private static boolean informed(BaseUser user) {
        return user.getCpf() != null && !user.getCpf().isBlank();
    }
}
