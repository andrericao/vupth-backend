package com.ospaulos.vupth.domain.payment.service;

import com.ospaulos.vupth.domain.establishment.exception.EstablishmentUnavailableException;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.owner.repository.OwnerRepository;
import com.ospaulos.vupth.domain.payment.exception.ProfessionalUnavailableException;
import com.ospaulos.vupth.domain.professional.model.Professional;
import com.ospaulos.vupth.domain.professional.repository.ProfessionalRepository;
import com.ospaulos.vupth.domain.shared.BusinessClock;
import com.ospaulos.vupth.domain.terms.service.TermsReadingService;
import com.ospaulos.vupth.domain.user.model.BaseUser;
import com.ospaulos.vupth.domain.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * DEC-273 com a DEC-327 (prazo-cpf-so-apos-leitura): ligado o Asaas REAL, quem recebe dinheiro (dono ou profissional) tem 7 dias,
 * contados da <b>leitura da versao exigida dos termos</b>, para informar o CPF; o prazo e de cada pessoa. Passado o prazo (a
 * meia-noite, no fuso da loja, do 7o dia depois da leitura), o CPF nulo trava: a loja do dono sem CPF some da lista e da busca e
 * nao recebe cliente; o profissional sem CPF nao recebe cliente (o resto da loja segue). Quem nao leu nao usa o app (o app o leva
 * aos termos), entao fica sem prazo e sem trava; nao ha prazo de reserva pelo Asaas. O CPF mora no usuario: o dono que tambem e
 * profissional e uma pessoa so, uma pendencia, nunca duas.
 */
@Service
@RequiredArgsConstructor
public class CpfLock {

    /** O motivo que o Partner le em {@code hidden_reason}. */
    public static final String CPF_PENDING = "CPF_PENDING";

    /** DEC-327: dias entre a leitura dos termos e a trava. */
    static final int DAYS_AFTER_READING = 7;

    private final PaymentGatewayService gateway;
    private final UserRepository users;
    private final ProfessionalRepository professionals;
    private final OwnerRepository owners;
    private final TermsReadingService terms;

    /** O Asaas REAL esta ligado: so ele pede o CPF (cpf-sem-asaas-ligado). Sem ele, ninguem fica pendente nem trava. */
    public boolean active() {
        return gateway.cpfLockStartsAt() != null;
    }

    public static boolean hasCpf(BaseUser user) {
        return user != null && user.getCpf() != null && !user.getCpf().isBlank();
    }

    /** A meia-noite (fuso da loja) do 7o dia depois da leitura: no dia X a loja ou o profissional sem CPF ja nao abre. */
    public static OffsetDateTime deadlineFrom(OffsetDateTime readAt) {
        if (readAt == null) {
            return null;
        }
        var zone = BusinessClock.zone();
        return readAt.atZoneSameInstant(zone).toLocalDate().plusDays(DAYS_AFTER_READING).atStartOfDay(zone).toOffsetDateTime();
    }

    /** O prazo do CPF desta pessoa; {@code null} sem o Asaas REAL ligado ou sem a leitura da versao exigida. */
    @Transactional(readOnly = true)
    public OffsetDateTime deadline(UUID userId) {
        if (userId == null || !active()) {
            return null;
        }
        return deadlineFrom(terms.readAtOfRequired(java.util.List.of(userId)).get(userId));
    }

    private static boolean passed(OffsetDateTime deadline) {
        return deadline != null && !OffsetDateTime.now().isBefore(deadline);
    }

    /** A pessoa esta travada: Asaas REAL ligado, sem CPF e com o prazo dela vencido. */
    @Transactional(readOnly = true)
    public boolean locked(BaseUser user) {
        return user != null && !hasCpf(user) && passed(deadline(user.getId()));
    }

    /** O mesmo, de uma vez para muitos (a lista e a busca): os ids travados. */
    @Transactional(readOnly = true)
    public Set<UUID> lockedAmong(Collection<BaseUser> people) {
        Set<UUID> out = new HashSet<>();
        if (people == null || people.isEmpty() || !active()) {
            return out;
        }
        Set<UUID> withoutCpf = new HashSet<>();
        people.stream().filter(Objects::nonNull).filter(u -> !hasCpf(u)).forEach(u -> withoutCpf.add(u.getId()));
        Map<UUID, OffsetDateTime> readAt = terms.readAtOfRequired(withoutCpf);
        readAt.forEach((id, at) -> {
            if (passed(deadlineFrom(at))) {
                out.add(id);
            }
        });
        return out;
    }

    /**
     * Recebe dinheiro (dono ou profissional), esta sem CPF e o prazo dele corre ou venceu (Asaas REAL ligado e termos lidos). Sem o
     * Asaas REAL ou sem a leitura, ninguem fica pendente. Assim, pendente sempre vem com o {@code cpf_deadline}.
     */
    @Transactional(readOnly = true)
    public boolean pending(UUID userId) {
        if (userId == null || !(professionals.existsById(userId) || owners.existsById(userId))) {
            return false;
        }
        boolean withoutCpf = users.findById(userId).map(u -> !hasCpf(u)).orElse(false);
        return withoutCpf && deadline(userId) != null;
    }

    /** A loja trava quando o dono esta travado. Loja sem dono (conta apagada) nao trava: ninguem recebe por ela. */
    @Transactional(readOnly = true)
    public boolean storeLocked(Establishment establishment) {
        return establishment != null && establishment.getOwner() != null && locked(establishment.getOwner().getBaseUser());
    }

    /** As lojas travadas de uma lista (uma consulta so). */
    @Transactional(readOnly = true)
    public Set<UUID> lockedStores(Collection<Establishment> establishments) {
        Set<UUID> out = new HashSet<>();
        if (establishments == null || establishments.isEmpty() || !active()) {
            return out;
        }
        Set<UUID> lockedOwners = lockedAmong(establishments.stream()
                .filter(e -> e.getOwner() != null).map(e -> e.getOwner().getBaseUser()).toList());
        for (Establishment e : establishments) {
            if (e.getOwner() != null && e.getOwner().getBaseUser() != null
                    && lockedOwners.contains(e.getOwner().getBaseUser().getId())) {
                out.add(e.getId());
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public boolean professionalLocked(Professional professional) {
        return professional != null && locked(professional.getBaseUser());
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
        java.util.List<BaseUser> people = new java.util.ArrayList<>();
        users.findAllById(list.stream().map(p -> p.id()).toList()).forEach(people::add);
        Set<UUID> locked = lockedAmong(people);
        return snapshot.withProfessionals(list.stream().filter(p -> !locked.contains(p.id())).toList());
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
