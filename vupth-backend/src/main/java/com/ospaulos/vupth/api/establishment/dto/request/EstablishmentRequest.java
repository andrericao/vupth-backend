package com.ospaulos.vupth.api.establishment.dto.request;

import com.ospaulos.vupth.domain.establishment.valueObject.EstablishmentStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.OpenStatus;
import com.ospaulos.vupth.domain.establishment.valueObject.ServiceType;
import jakarta.validation.constraints.NotNull;

import java.util.Set;
import java.util.UUID;

public record EstablishmentRequest(
        UUID ownerId, // aceito e ignorado: o dono e sempre quem esta logado
        @NotNull Set<ServiceType> services,
        @NotNull String name,
        @NotNull String urlImage,
        @NotNull EstablishmentStatus status,
        @NotNull OpenStatus openStatus,
        ServiceType serviceType) {
}
