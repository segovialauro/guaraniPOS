package com.guarani.pos.treasury;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.assertj.core.api.Assertions.*;

class BankStatementTest {
    @Test void excelPreservesDatesAndSignedDebits() throws Exception {
        try(var book=new XSSFWorkbook(); var out=new ByteArrayOutputStream()) {
            var sheet=book.createSheet();
            var header=sheet.createRow(0);
            for(String name:new String[]{"Fecha","Referencia","Crédito","Débito"})
                header.createCell(header.getPhysicalNumberOfCells()).setCellValue(name);
            var row=sheet.createRow(1);
            var date=row.createCell(0);
            date.setCellValue(LocalDate.of(2027,1,2));
            var style=book.createCellStyle();
            style.setDataFormat((short)14);
            date.setCellStyle(style);
            row.createCell(1).setCellValue("001");
            row.createCell(3).setCellValue(450.25);
            book.write(out);
            var line=BankStatement.read(new MockMultipartFile("file","test.xlsx",null,out.toByteArray())).get(0);
            assertThat(line.date()).hasToString("2027-01-02");
            assertThat(line.amount()).isEqualByComparingTo("-450.25");
            assertThat(line.reference()).isEqualTo("001");
        }
    }

    @Test void csvQuotesAndInvalidDates() {
        var header="Fecha,Referencia,Importe\n";
        var csv=header+"01/01/2027,\"A,B\",\"120,50\"";
        assertThat(BankStatement.read(new MockMultipartFile("file","a.csv",null,csv.getBytes()))
            .get(0).reference()).isEqualTo("A,B");
        assertThatThrownBy(()->BankStatement.read(new MockMultipartFile("file","a.csv",null,
            (header+"31/02/2027,A,100").getBytes()))).hasMessageContaining("Fila 2");
    }
}
