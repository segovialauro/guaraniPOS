package com.guarani.pos.sale.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record SaleItemRequest(
        @NotNull Long productId,
        @NotNull @DecimalMin(value = "0.01", inclusive = true) @Digits(integer = 13, fraction = 2) BigDecimal quantity,
        @DecimalMin(value = "0.00", inclusive = true) @Digits(integer = 13, fraction = 2) BigDecimal discountAmount
) {
}
