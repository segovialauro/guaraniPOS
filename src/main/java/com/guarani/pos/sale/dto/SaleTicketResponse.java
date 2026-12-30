package com.guarani.pos.sale.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record SaleTicketResponse(
        Long saleId,
        String operationNumber,
        String companyName,
        String companyRuc,
        String customerName,
        String cashierName,
        String sellerName,
        LocalDateTime date,
        String paymentMethod,
        String fiscalDocumentType,
        String fiscalInvoiceNumber,
        String fiscalTimbradoNumber,
        String fiscalEstablishmentCode,
        String fiscalExpeditionPoint,
        String electronicCdc,
        String electronicQrUrl,
        String electronicStatus,
        String status,
        String observation,
        BigDecimal subtotal,
        BigDecimal discountTotal,
        BigDecimal returnTotal,
        BigDecimal total,
        BigDecimal amountReceived,
        BigDecimal changeDue,
        List<SalePaymentResponse> payments,
        List<SaleTicketDetailResponse> items,
        SaleVatSummaryResponse vatSummary
) {
}
