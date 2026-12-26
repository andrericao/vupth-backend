package com.ospaulos.vupth.api.report.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * Relatorio agregado do proprio profissional (GET /professional/me/reports).
 *
 * Totais do periodo (atendimentos FINALIZADOS do profissional autenticado),
 * para as telas de relatorio dia/semana/mes do app parceiro.
 *
 * @param totalAttendances   quantidade de atendimentos FINISHED no periodo
 * @param totalRevenue       soma de total_value dos FINISHED
 * @param avgDurationMinutes media de duration_minutes (0 se nao houver dados)
 * @param topService         ServiceItemType mais frequente (nome do enum; null se vazio)
 */
public record ProfessionalReportResponse(
        long totalAttendances,
        BigDecimal totalRevenue,
        double avgDurationMinutes,
        String topService,
        // Receita LIQUIDA: soma do que o profissional recebe nos atendimentos com divisao congelada.
        BigDecimal netRevenue,
        // Atendimentos SEM divisao (servico legado / anteriores a 16/09): se > 0, o liquido esta
        // incompleto e o app deve dizer isso em vez de mostrar o numero como o todo.
        long attendancesWithoutSplit,
        // Expediente real do profissional por dia (Partner S4).
        List<WorkdayResponse> workdays,
        // pagamento-pix (10/10): dos finalizados do periodo, quantos o cliente ainda deve (DEC-531: o "nao recebi" e o
        // Pix do app nao pago) e o valor dos servicos deles. Pago, sai daqui.
        long paymentPendingCount,
        BigDecimal paymentPendingValue,
        // relatorio-sem-multa (DEC-83): os nao realizados pelos tres motivos e os concluidos com atraso do cliente.
        // So a contagem: a multa e do app.
        OwnerReportResponse.NotRealized notRealized,
        long finishedLate,
        // relatorio-do-profissional-recebimento (PAR-3): o que o profissional recebe e as taxas (as do relatorio do dono) por corte e
        // no periodo; a divida do pagamento por fora (DEC-109) so a REAL aberta entra em pending_debt (a simulada, de teste, vai a parte).
        @com.fasterxml.jackson.annotation.JsonProperty("receives_total") BigDecimal receivesTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("fees_total") BigDecimal feesTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("pending_debt_total") BigDecimal pendingDebtTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("pending_debt_simulated_total") BigDecimal pendingDebtSimulatedTotal,
        List<Cut> cuts,
        // bonificacao-diferenca-paga-pelo-app (DEC-127): os saldos compensados do periodo. to_receive = o app lhe deve; to_pay = ele deve
        // ao app; net = to_receive − to_pay. Por corte, o calculo vem em cuts[].breakdown.
        @com.fasterxml.jackson.annotation.JsonProperty("to_receive_total") BigDecimal toReceiveTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("to_pay_total") BigDecimal toPayTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("net_total") BigDecimal netTotal,
        // totais-de-dinheiro-prontos (DEC-479): as parcelas do periodo, de todos os concluidos e so dos recebidos (DEC-531)
        @com.fasterxml.jackson.annotation.JsonProperty("parcels_total") ReportParcels parcelsTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("parcels_paid_total") ReportParcels parcelsPaidTotal,
        // pending_debt_total ja vem com o abatimento descontado (DEC-343); aqui os dois lados: a divida dos cortes por fora e o abatido
        @com.fasterxml.jackson.annotation.JsonProperty("debt_total") BigDecimal debtTotal,
        @com.fasterxml.jackson.annotation.JsonProperty("abated_total") BigDecimal abatedTotal
) {

    /** Um corte finalizado: {@code receives} e {@code fees} nulos quando o servico e legado (sem divisao congelada). */
    public record Cut(
            @com.fasterxml.jackson.annotation.JsonProperty("attendance_id") java.util.UUID attendanceId,
            @com.fasterxml.jackson.annotation.JsonProperty("finished_at") java.time.OffsetDateTime finishedAt,
            @com.fasterxml.jackson.annotation.JsonProperty("total_value") BigDecimal totalValue,
            BigDecimal receives,
            BigDecimal fees,
            @com.fasterxml.jackson.annotation.JsonProperty("pending_debt") BigDecimal pendingDebt,
            @com.fasterxml.jackson.annotation.JsonProperty("pending_debt_simulated") BigDecimal pendingDebtSimulated,
            // DEC-127: valor do corte, do profissional, do cliente e o que o app cobre, com a flag PAGAMENTO COM DESCONTO
            com.ospaulos.vupth.domain.payment.DiscountBreakdown breakdown,
            // relatorio-explica-valores (DEC-166): servico, taxas, multa, total e para quem vai cada parte; charged=false no modo teste
            ValueComposition composition,
            // pagamento-declarado-contestavel (F4): "declarado" ate o cliente confirmar; contestado = o cliente disse que nao pagou
            @com.fasterxml.jackson.annotation.JsonProperty("payment_declared") boolean paymentDeclared,
            @com.fasterxml.jackson.annotation.JsonProperty("payment_contested") boolean paymentContested,
            // campanha-no-corte (DEC-202): o nome da campanha do corte (nulo sem campanha; o desconto esta em breakdown.discount)
            // e se a campanha paga o profissional
            @com.fasterxml.jackson.annotation.JsonProperty("campaign_name") String campaignName,
            @com.fasterxml.jackson.annotation.JsonProperty("campaign_pays_professional") boolean campaignPaysProfessional,
            // totais-de-dinheiro-prontos (DEC-479): as parcelas do corte e se ele ja foi pago
            ReportParcels parcels,
            boolean paid,
            // DEC-531: conta como recebido; falso com o "nao recebi", o Pix do app nao pago e o estornado
            boolean received) {
    }
}
