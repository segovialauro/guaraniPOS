package com.guarani.pos.sale.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

public record SalePaymentRequest(
        @NotBlank String method,
        @DecimalMin(value = "0.01", inclusive = true) @Digits(integer = 13, fraction = 2) BigDecimal amount,
        String reference,
        @jakarta.validation.Valid Financing financing
) {
    public SalePaymentRequest(String method, BigDecimal amount, String reference) {
        this(method,amount,reference,null);
    }
}
