package com.ospaulos.vupth.api.report.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ospaulos.vupth.domain.attendance.model.Attendance;
import com.ospaulos.vupth.domain.serviceItem.valueObject.PriceSplit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;

/**
 * totais-de-dinheiro-prontos (DEC-479): para onde foi cada parte do dinheiro de um corte, ou de varios somados, so com o que ficou
 * gravado no atendimento. O app mostra, sem conta. Sempre fecha ao centavo:
 * <pre>client_total = receives + gateway_fee + app_fee + rounding_fee + without_split_value + penalty + fit_in_extra - discount</pre>
 * {@code receives} segue a chave de taxa (DEC-186): desligada, o profissional recebe o preco inteiro e as taxas vem zero. Corte com
 * servico antigo nao tem a divisao gravada: o preco dele vai inteiro em {@code without_split_value}, sem estimar.
 */
public record ReportParcels(
        @JsonProperty("client_total") BigDecimal clientTotal,
        @JsonProperty("receives") BigDecimal receives,
        @JsonProperty("gateway_fee") BigDecimal gatewayFee,
        @JsonProperty("app_fee") BigDecimal appFee,
        @JsonProperty("rounding_fee") BigDecimal roundingFee,
        @JsonProperty("without_split_value") BigDecimal withoutSplitValue,
        @JsonProperty("without_split_count") long withoutSplitCount,
        @JsonProperty("penalty") BigDecimal penalty,
        @JsonProperty("fit_in_extra") BigDecimal fitInExtra,
        @JsonProperty("discount") BigDecimal discount) {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    /** {@code feesActive}: a chave de taxa do profissional; {@code penalty}: a multa cobrada neste corte (e do app). */
    public static ReportParcels of(Attendance a, BigDecimal penalty, boolean feesActive) {
        BigDecimal price = money(a.getTotalValue());
        BigDecimal fine = money(penalty);
        BigDecimal extra = money(a.getFitInExtra());
        BigDecimal off = money(a.getDiscount()).min(price);
        BigDecimal client = price.subtract(off).add(fine).add(extra);
        if (a.getProReceives() == null) {
            return new ReportParcels(client, ZERO, ZERO, ZERO, ZERO, price, 1, fine, extra, off);
        }
        if (!feesActive) {
            return new ReportParcels(client, price, ZERO, ZERO, ZERO, ZERO, 0, fine, extra, off);
        }
        BigDecimal platform = money(a.getPlatformFee());
        BigDecimal percent = price.multiply(PriceSplit.APP_RATE).setScale(2, RoundingMode.HALF_UP).min(platform);
        return new ReportParcels(client, money(a.getProReceives()), money(a.getIntermediaryFee()), percent, platform.subtract(percent),
                ZERO, 0, fine, extra, off);
    }

    public static ReportParcels sum(List<ReportParcels> all) {
        return new ReportParcels(sum(all, ReportParcels::clientTotal), sum(all, ReportParcels::receives), sum(all, ReportParcels::gatewayFee),
                sum(all, ReportParcels::appFee), sum(all, ReportParcels::roundingFee), sum(all, ReportParcels::withoutSplitValue),
                all.stream().mapToLong(ReportParcels::withoutSplitCount).sum(), sum(all, ReportParcels::penalty),
                sum(all, ReportParcels::fitInExtra), sum(all, ReportParcels::discount));
    }

    private static BigDecimal sum(List<ReportParcels> all, Function<ReportParcels, BigDecimal> part) {
        return all.stream().map(part).reduce(ZERO, BigDecimal::add);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }
}
