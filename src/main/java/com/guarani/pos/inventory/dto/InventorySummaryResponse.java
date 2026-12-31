package com.guarani.pos.inventory.dto;

import java.math.BigDecimal;
import java.util.List;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public record InventorySummaryResponse(
        BigDecimal inventoryValue,
        BigDecimal totalUnits,
        int activeProducts,
        int lowStockItems,
        long monthlyMovements,
        List<String> categories
) {
}
