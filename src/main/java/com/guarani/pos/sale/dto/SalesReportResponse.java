package com.guarani.pos.sale.dto;

import java.util.List;
import java.math.BigDecimal;
import java.time.LocalDateTime;

public record SalesReportResponse(
        SalesReportSummaryResponse summary,
        List<SalesByDayReportResponse> byDay,
        List<SalesByCashierReportResponse> byCashier,
        List<Seller> bySeller,
        List<TopProductReportResponse> topProducts,
        List<Incident> incidents
) {
    public record Seller(Long sellerId, String sellerName, long orderCount, long directCount,
                         long canceledCount, BigDecimal grossTotal, BigDecimal discountTotal,
                         BigDecimal returnTotal, BigDecimal netTotal, BigDecimal averageTicket) {}

    public record Incident(String operationNumber, LocalDateTime date, String customerName,
                           String status, BigDecimal amount, String reason) {}
}
