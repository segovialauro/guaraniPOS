package com.guarani.pos.dashboard.dto;

import java.math.BigDecimal;

public record DashboardSummaryResponse(
        String companyName,
        java.time.LocalDate licenseDueDate,
        long todaySalesCount,
        BigDecimal todaySalesAmount,
        long monthSalesCount,
        BigDecimal monthSalesAmount,
        long lowStockCount,
        long replenishmentCount,
        long pendingBudgetsCount,
        long overduePromissoryNotesCount,
        long activeUsersCount
) {}
