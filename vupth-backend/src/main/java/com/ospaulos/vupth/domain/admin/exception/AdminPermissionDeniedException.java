package com.ospaulos.vupth.domain.admin.exception;

import com.ospaulos.vupth.domain.admin.model.AdminPermission;

/** O usuario do painel nao tem a permissao da rota. Vira {@code 403 ADMIN_PERMISSION_DENIED}. */
public class AdminPermissionDeniedException extends RuntimeException {

    private final AdminPermission required;

    public AdminPermissionDeniedException(AdminPermission required) {
        super(messageFor(required));
        this.required = required;
    }

    /** O texto fixo da recusa: so a permissao que falta, nada do erro nem do pedido. */
    public static String messageFor(AdminPermission required) {
        return required == null
                ? "Esta área do painel é só do administrador principal."
                : "Você não tem permissão para esta área do painel (" + required + ").";
    }

    public AdminPermission getRequired() {
        return required;
    }
}
