package com.guarani.pos.purchase.dto;

import java.math.BigDecimal;

public record PurchaseSummaryResponse(
        BigDecimal monthlyTotal,
        BigDecimal pendingTotal,
        BigDecimal payableTotal,
        long pendingCount,
        java.time.LocalDate asOf,
        BigDecimal overdue,
        BigDecimal due7,
        BigDecimal due15,
        BigDecimal due30,
        BigDecimal undated
) {
}
