package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.owner.repository.OwnerRepository;
import com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * DEC-273 (cpf-prazo-e-trava): ligado o Asaas REAL, quem recebe dinheiro (dono ou profissional) tem os 7 dias do aviso para
 * informar o CPF. Passado o prazo ({@link PaymentGatewayService#cpfRequired()}), o CPF nulo trava: a loja do dono sem CPF some da
 * lista e da busca e nao recebe cliente; o profissional sem CPF nao recebe cliente (o resto da loja segue). O CPF mora no usuario,
 * entao o dono que tambem e profissional e uma pessoa so: uma pendencia, nunca duas.
 */
@Service
@RequiredArgsConstructor
public class CpfLock {

    /** O motivo que o Partner le em {@code hidden_reason}. */
    public static final String CPF_PENDING = "CPF_PENDING";

    private final PaymentGatewayService gateway;
    private final UserRepository users;
    private final ProfessionalRepository professionals;
    private final OwnerRepository owners;

    /** A trava vale agora (Asaas REAL ligado e os 7 dias do aviso vencidos). */
    public boolean active() {
        return gateway.cpfRequired();
    }

    public static boolean hasCpf(BaseUser user) {
        return user != null && user.getCpf() != null && !user.getCpf().isBlank();
    }

    /**
     * Recebe dinheiro (dono ou profissional) e esta sem CPF, com o Asaas REAL ligado (prazo correndo ou vencido). Sem o Asaas REAL
     * ligado (desligado, sandbox ou sem o dia da conexao) ninguem fica pendente: so ele pede o CPF (DEC-273, cpf-sem-asaas-ligado).
     * Assim, pendente sempre vem com o {@code cpf_deadline}.
     */
    @Transactional(readOnly = true)
    public boolean pending(UUID userId) {
        if (userId == null || gateway.cpfLockStartsAt() == null
                || !(professionals.existsById(userId) || owners.existsById(userId))) {
            return false;
        }
        return users.findById(userId).map(u -> !hasCpf(u)).orElse(false);
    }

    /** A loja trava quando o dono esta sem CPF. Loja sem dono (conta apagada) nao trava: ninguem recebe por ela. */
    public boolean storeLocked(Establishment establishment) {
        return active() && ownerWithoutCpf(establishment);
    }

    /** Sem olhar o relogio da trava: para quem ja sabe que ela vale (a lista inteira consulta {@link #active()} uma vez). */
    public static boolean ownerWithoutCpf(Establishment establishment) {
        return establishment.getOwner() != null && !hasCpf(establishment.getOwner().getBaseUser());
    }

    public boolean professionalLocked(Professional professional) {
        return active() && professional != null && !hasCpf(professional.getBaseUser());
    }

    /**
     * O snapshot publico da loja ({@code professionals-with-queue}): o profissional travado nao aparece ao cliente. O dono e os
     * profissionais da propria loja continuam vendo todos (a tela do Partner le a mesma rota).
     */
    @Transactional(readOnly = true)
    public com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse forClients(
            com.ospaulos.vupth.api.establishment.dto.response.EstablishmentWithProfessionalsResponse snapshot, UUID viewerId) {
        if (snapshot == null || snapshot.professionals() == null || !active()) {
            return snapshot;
        }
        var list = snapshot.professionals();
        boolean staff = viewerId != null
                && (viewerId.equals(snapshot.ownerId()) || list.stream().anyMatch(p -> viewerId.equals(p.id())));
        if (staff) {
            return snapshot;
        }
        java.util.Set<UUID> withCpf = new java.util.HashSet<>();
        users.findAllById(list.stream().map(p -> p.id()).toList()).forEach(u -> {
            if (hasCpf(u)) {
                withCpf.add(u.getId());
            }
        });
        return snapshot.withProfessionals(list.stream().filter(p -> withCpf.contains(p.id())).toList());
    }

    /** Entrada de cliente (fila, agendamento, pedido de corte): a loja travada responde 409 ESTABLISHMENT_UNAVAILABLE. */
    public void assertStoreAcceptsClients(Establishment establishment) {
        if (storeLocked(establishment)) {
            throw new EstablishmentUnavailableException(establishment.getId());
        }
    }

    /** O mesmo para o profissional: 409 PROFESSIONAL_UNAVAILABLE (o cliente escolhe outro). */
    public void assertProfessionalAcceptsClients(Professional professional) {
        if (professionalLocked(professional)) {
            throw new ProfessionalUnavailableException(professional.getId());
        }
    }
}
