package com.guarani.pos.purchase.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record PurchaseItemRequest(
        @NotNull
        Long productId,

        @NotNull
        @DecimalMin(value = "0.0", inclusive = false)
        @jakarta.validation.constraints.Digits(integer = 13, fraction = 2)
        BigDecimal quantity,

        @NotNull
        @DecimalMin(value = "0.0", inclusive = false)
        @jakarta.validation.constraints.Digits(integer = 13, fraction = 2)
        BigDecimal costPrice
) {
}
