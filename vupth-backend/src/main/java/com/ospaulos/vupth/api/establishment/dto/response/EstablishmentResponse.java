package com.ospaulos.vupth.api.establishment.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.api.address.dto.response.AddressResponse;
import com.ospaulos.vupth.domain.establishment.model.Establishment;
import com.ospaulos.vupth.domain.establishment.valueObject.ServiceType;
import jakarta.validation.constraints.NotNull;

import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

public record EstablishmentResponse(
        @NotNull UUID id,
        @NotNull Set<ServiceType> services,
        @NotNull String name,
        ServiceType serviceType,
        String urlImage,
        // Nullable desde "apagar a conta" (S19): quando o dono apaga a conta, a loja sobrevive
        // SEM dono (os atendimentos dela pertencem tambem aos clientes e aos profissionais).
        // Era @NotNull, e o mapper fazia getOwner().getId() cru — bastava uma loja sem dono para
        // a listagem publica inteira responder 500.
        UUID ownerId,

        String phone,
        String instagram,

        @JsonProperty("opening_time")
        LocalTime openingTime,

        @JsonProperty("closing_time")
        LocalTime closingTime,

        // Menor tempo de espera (min) entre os profissionais da loja, em minutos.
        // null quando a loja nao tem profissional com servico (sem disponibilidade).
        // Preenchido apenas na busca/listagem publica (GET /establishment).
        @JsonProperty("estimated_wait_minutes")
        Integer estimatedWaitMinutes,

        // Quantidade de profissionais afiliados COM ao menos um servico (mesmo
        // conjunto que alimenta estimated_wait_minutes). null fora da listagem publica.
        // O front-client usa pra decidir se mostra uma loja FECHADA na Home: so exibe
        // as fechadas com available_professionals > 0 (ha profissional pra agendar a
        // reabertura). Independe de open_status e de o profissional estar ocupado agora.
        @JsonProperty("available_professionals")
        Integer availableProfessionals,

        @JsonProperty("open_status")
        String openStatus,

        // "Aberto agora" efetivo. Campo de LEITURA derivado — nao muda o open_status persistido.
        // ⚠️ Desde 19/09 ele e IGUAL a open_status == OPEN: o horario publicado virou o plano do
        // dia (guia auto-fechamento e agenda) e nao fecha mais uma loja que esta atendendo. Ate
        // 18/09 exigia tambem estar dentro de [opening_time, closing_time), e era isso que punha a
        // loja como aberta no app do parceiro e fechada no do cliente, na mesma resposta.
        @JsonProperty("is_open")
        boolean isOpen,

        @JsonProperty("status")
        String status,

        // Endereco principal da loja (Partner BUG4). null quando a loja ainda nao tem endereco.
        // O front le data.address para exibir localizacao no read-back do establishment.
        AddressResponse address,

        // Distancia em km ate a coordenada enviada na busca (GET /establishment?lat=&lng=).
        // Arredondada em 2 casas — e o numero que o card mostra ("2,3 km"), o front NAO recalcula.
        // null em dois casos distintos: (a) a busca nao mandou lat/lng, ou (b) mandou, mas ESTA loja
        // nao tem coordenada — nesse caso ela vai para o FIM da lista em vez de sumir (so some se a
        // busca tambem mandar um radiusKm explicito).
        @JsonProperty("distance_km")
        Double distanceKm,

        // Avaliacao da loja (campos-do-historico, pedido do Client 11/07), so na listagem publica:
        // rating_average = soma das notas / soma dos votos dos profissionais (PONDERADA, nao media
        // de medias), 2 casas; rating_count = total de votos; rating_best = a maior media entre os
        // profissionais. rating_average e rating_best null sem voto (ou fora da listagem).
        @JsonProperty("rating_average")
        Double ratingAverage,

        @JsonProperty("rating_count")
        Long ratingCount,

        @JsonProperty("rating_best")
        Double ratingBest,

        // horario-na-listagem (BAK-19, pedido do Client CLI-24, DEC-159): a proxima abertura do horario
        // publicado (hoje, se ainda nao passou da hora; senao o proximo dia aberto, ate 14 dias a frente).
        // So informacao: nao muda a regra de abertura (is_open/open_status). null sem horario configurado.
        // O horario de HOJE ja vem em opening_time/closing_time (null se hoje fecha).
        @JsonProperty("next_open")
        NextOpen nextOpen,

        // DEC-273 (cpf-prazo-e-trava): false quando a loja esta travada (dono sem CPF depois do prazo do Asaas). O link
        // direto mostra "Loja indisponivel"; entrar na fila ou agendar devolve 409 ESTABLISHMENT_UNAVAILABLE.
        @JsonProperty("available")
        boolean available,

        // DEC-273: por que a loja nao aparece para os clientes ("CPF_PENDING"); null quando aparece. O Partner mostra o aviso.
        @JsonProperty("hidden_reason")
        String hiddenReason,
        // fuso-da-loja (DEC-519): o fuso da loja, pelo nome (ex.: America/Manaus)
        @com.fasterxml.jackson.annotation.JsonProperty("time_zone") String timeZone,
        // DEC-585: alguem recebe na fila agora. true = estimated_wait_minutes e so de quem recebe; false = ninguem recebe (o numero nao
        // vale como "sem fila"). So na listagem publica; null fora dela.
        @JsonProperty("queue_open") Boolean queueOpen
) {
    /** A proxima abertura: o dia (da loja) e a hora. */
    public record NextOpen(java.time.LocalDate date, java.time.LocalTime opens) {}

    public static EstablishmentResponse fromEntity(Establishment establishment) {
        return fromEntity(establishment, null, null);
    }

    public static EstablishmentResponse fromEntity(Establishment establishment,
                                                   Integer estimatedWaitMinutes,
                                                   Integer availableProfessionals) {
        return new EstablishmentResponse(
                establishment.getId(),
                establishment.getServices() != null ? Set.copyOf(establishment.getServices()) : Set.of(),
                establishment.getName(),
                establishment.getServiceType(),
                establishment.getUrlImage(),
                establishment.getOwner() != null ? establishment.getOwner().getId() : null,
                establishment.getPhone(),
                establishment.getInstagram(),
                establishment.todayOpens(),
                establishment.todayCloses(),
                estimatedWaitMinutes,
                availableProfessionals,
                establishment.getOpenStatus() != null ? establishment.getOpenStatus().name() : null,
                establishment.isOpenNow(),
                establishment.getStatus() != null ? establishment.getStatus().name() : null,
                AddressResponse.fromEntity(establishment.getMainAddress()),
                null,
                null,
                null,
                null,
                nextOpenOf(establishment),
                true,
                null,
                establishment.getTimeZone(),
                null
        );
    }

    /**
     * Copia com a distancia preenchida (fatia B do GPS). Wither em vez de mais um parametro no
     * {@code fromEntity} de proposito: a distancia so existe na listagem publica quando a busca
     * mandou coordenada, e ela e calculada DEPOIS do mapeamento, junto com a ordenacao.
     */
    public EstablishmentResponse withDistanceKm(Double distanceKm) {
        return new EstablishmentResponse(
                id, services, name, serviceType, urlImage, ownerId, phone, instagram,
                openingTime, closingTime, estimatedWaitMinutes, availableProfessionals,
                openStatus, isOpen, status, address, distanceKm, ratingAverage, ratingCount, ratingBest, nextOpen,
                available, hiddenReason, timeZone, queueOpen);
    }

    /** Copia com o "alguem recebe na fila agora", so na listagem publica. */
    public EstablishmentResponse withQueueOpen(boolean queueOpen) {
        return new EstablishmentResponse(
                id, services, name, serviceType, urlImage, ownerId, phone, instagram,
                openingTime, closingTime, estimatedWaitMinutes, availableProfessionals,
                openStatus, isOpen, status, address, distanceKm, ratingAverage, ratingCount, ratingBest, nextOpen,
                available, hiddenReason, timeZone, queueOpen);
    }

    /** Copia com a avaliacao da loja — calculada em lote na listagem publica, depois do mapeamento. */
    public EstablishmentResponse withRating(Double ratingAverage, Long ratingCount, Double ratingBest) {
        return new EstablishmentResponse(
                id, services, name, serviceType, urlImage, ownerId, phone, instagram,
                openingTime, closingTime, estimatedWaitMinutes, availableProfessionals,
                openStatus, isOpen, status, address, distanceKm, ratingAverage, ratingCount, ratingBest, nextOpen,
                available, hiddenReason, timeZone, queueOpen);
    }

    /** DEC-273: a loja travada pelo CPF do dono — indisponivel ao cliente, com o motivo para o Partner. */
    public EstablishmentResponse lockedByCpf() {
        return new EstablishmentResponse(
                id, services, name, serviceType, urlImage, ownerId, phone, instagram,
                openingTime, closingTime, estimatedWaitMinutes, availableProfessionals,
                openStatus, isOpen, status, address, distanceKm, ratingAverage, ratingCount, ratingBest, nextOpen,
                false, com.ospaulos.vupth.domain.payment.service.CpfLock.CPF_PENDING, timeZone, queueOpen);
    }

    private static NextOpen nextOpenOf(Establishment establishment) {
        var next = establishment.nextOpening();
        return next == null ? null : new NextOpen(next.date(), next.opens());
    }
}
