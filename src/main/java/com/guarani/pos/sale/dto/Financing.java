package com.guarani.pos.sale.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import jakarta.validation.constraints.*;

public record Financing(
        @NotNull @PositiveOrZero @Digits(integer=13, fraction=2) BigDecimal deposit,
        @NotNull @Pattern(regexp="EFECTIVO|TRANSFERENCIA") String depositMethod,
        @Min(1) @Max(60) int count,
        @NotNull @Pattern(regexp="SEMANAL|QUINCENAL|MENSUAL") String frequency,
        @NotNull @PositiveOrZero @DecimalMax("100") @Digits(integer=3, fraction=2) BigDecimal rate) {

    public record Portion(LocalDate dueDate, BigDecimal amount) {}
    public record Plan(BigDecimal principal, BigDecimal interest, BigDecimal debt, List<Portion> installments) {}

    public Plan calculate(BigDecimal total, LocalDate first) {
        BigDecimal principal = total.subtract(deposit);
        if (principal.signum()<=0 || deposit.signum()<0 || count<1 || count>60 || rate.signum()<0
                || rate.compareTo(BigDecimal.valueOf(100))>0 || first==null || first.getYear()>9994
                || first.isBefore(LocalDate.now(java.time.ZoneId.of("America/Asuncion"))))
            throw new IllegalArgumentException("Revisá la entrega, las cuotas, la tasa y el primer vencimiento.");
        BigDecimal interest = principal.multiply(rate).movePointLeft(2).setScale(0,RoundingMode.HALF_UP);
        BigDecimal debt = principal.add(interest);
        BigDecimal base = debt.divide(BigDecimal.valueOf(count),0,RoundingMode.DOWN);
        if (base.signum()==0 || debt.compareTo(new BigDecimal("9999999999999.99"))>0)
            throw new IllegalArgumentException("Importe fuera del rango permitido para las cuotas.");
        var rows = IntStream.range(0,count).mapToObj(i -> {
            LocalDate date = switch (frequency) {
                case "SEMANAL" -> first.plusWeeks(i);
                case "QUINCENAL" -> first.plusDays(15L*i);
                case "MENSUAL" -> first.plusMonths(i);
                default -> throw new IllegalArgumentException("Frecuencia inválida.");
            };
            return new Portion(date, i==count-1 ? debt.subtract(base.multiply(BigDecimal.valueOf(i))) : base);
        }).toList();
        return new Plan(principal,interest,debt,rows);
    }
}
