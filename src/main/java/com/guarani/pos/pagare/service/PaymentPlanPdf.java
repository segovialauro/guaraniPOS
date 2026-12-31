package com.guarani.pos.pagare.service;

import com.guarani.pos.pagare.model.Pagare;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class PaymentPlanPdf {
    private static String money(BigDecimal amount) {
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("es-PY")).format(amount);
    }

    static byte[] render(List<Pagare> rows) {
        var sale = rows.get(0).getSale();
        var company = sale.getCompany();
        var customer = sale.getCustomer();
        var output = new ByteArrayOutputStream();
        var doc = new Document(PageSize.A4);
        PdfWriter.getInstance(doc,output);
        doc.open();
        doc.add(new Paragraph(company.getName(), new Font(Font.HELVETICA,16,Font.BOLD)));
        doc.add(new Paragraph("PLAN DE PAGOS   /   " + sale.getNumeroOperacion(),new Font(Font.HELVETICA,14,Font.BOLD)));
        var date = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        doc.add(new Paragraph("Cliente: " + customer.getNombre() + "    Emisión: " + date.format(rows.get(0).getFechaEmision())));
        doc.add(new Paragraph("Precio: Gs. " + money(sale.getTotal()) + "    Entrega: Gs. " + money(sale.getDeposit())));
        doc.add(new Paragraph("Capital: Gs. " + money(sale.getTotal().subtract(sale.getDeposit()))
                + "    Interés único: " + sale.getRate() + "% (Gs. " + money(sale.getInterest()) + ")"));
        doc.add(new Paragraph("Total con entrega: Gs. " + money(sale.getTotal().add(sale.getInterest()))
                + "    Frecuencia original: " + sale.getFrequency()));
        if (rows.stream().anyMatch(n -> n.getOrigin()!=null))
            doc.add(new Paragraph("Calendario actualizado por refinanciación sin interés adicional."));
        var table = new PdfPTable(new float[]{1,3,2,2,2,2});
        table.setWidthPercentage(100);
        table.setSpacingBefore(18);
        table.setHeaderRows(1);
        for (String title : List.of("Nº","Documento","Vence","Cuota (Gs.)","Saldo (Gs.)","Estado")) table.addCell(title);
        int i=0;
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Asuncion"));
        for (var row : rows) {
            table.addCell(String.valueOf(++i));
            table.addCell(row.getNumeroPagare());
            table.addCell(date.format(row.getFechaVencimiento()));
            table.addCell(money(row.getMonto()));
            table.addCell(money(row.getSaldo()));
            table.addCell(row.getSaldo().signum()>0 && row.getFechaVencimiento().isBefore(today) ? "VENCIDO" : row.getEstado());
        }
        doc.add(table);
        doc.add(new Paragraph("Saldo al " + date.format(today) + ": Gs. "
                + money(rows.stream().map(Pagare::getSaldo).reduce(BigDecimal.ZERO,BigDecimal::add))));
        doc.add(new Paragraph("Documento informativo. No constituye comprobante de pago."));
        doc.close();
        return output.toByteArray();
    }
}
