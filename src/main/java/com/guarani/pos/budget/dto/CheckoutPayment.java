package com.guarani.pos.budget.dto;

import com.guarani.pos.sale.dto.SalePaymentRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;

public record CheckoutPayment(
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal amountReceived,
        @NotEmpty List<@NotNull @Valid SalePaymentRequest> payments) {}
