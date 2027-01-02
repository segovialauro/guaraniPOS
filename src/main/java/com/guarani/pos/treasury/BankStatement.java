package com.guarani.pos.treasury;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.DateTimeException;
import java.time.format.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.springframework.web.multipart.MultipartFile;

public final class BankStatement {
    public record Line(int row,LocalDate date,String reference,BigDecimal amount) {}
    private static final DateTimeFormatter LOCAL=DateTimeFormatter.ofPattern("d/M/uuuu")
            .withResolverStyle(ResolverStyle.STRICT);
    private final List<Line> lines=new ArrayList<>();
    private final Map<String,Integer> columns=new HashMap<>();

    public static List<Line> read(MultipartFile file) {
        if(file.isEmpty() || file.getSize()>1_048_576)
            throw new IllegalArgumentException("Seleccioná un extracto de hasta 1 MB.");
        var parser=new BankStatement();
        String name=Objects.toString(file.getOriginalFilename(),"").toLowerCase(Locale.ROOT);
        try(var in=file.getInputStream()) {
            if(name.endsWith(".csv")) parser.csv(in);
            else if(name.endsWith(".xlsx") || name.endsWith(".xls")) parser.excel(in);
            else throw new IllegalArgumentException("Usá CSV, XLS o XLSX.");
        } catch(IllegalArgumentException e) {
            throw e;
        } catch(Exception e) {
            throw new IllegalArgumentException("No se pudo leer el extracto. Usá Excel sin contraseña o CSV UTF-8.",e);
        }
        if(parser.lines.isEmpty()) throw new IllegalArgumentException("No hay movimientos para revisar.");
        return parser.lines;
    }

    private void excel(InputStream in) throws IOException {
        try(Workbook book=WorkbookFactory.create(in)) {
            var formatter=new DataFormatter(Locale.US);
            for(Row row:book.getSheetAt(0)) {
                if(row.getLastCellNum()>64) throw new IllegalArgumentException("Máximo 64 columnas.");
                var fields=new ArrayList<String>();
                for(int i=0;i<row.getLastCellNum();i++) {
                    Cell c=row.getCell(i);
                    if(c==null) fields.add("");
                    else fields.add(switch(c.getCellType()) {
                        case FORMULA,ERROR -> throw new IllegalArgumentException("Fila "+(row.getRowNum()+1)+": usá valores sin fórmulas ni errores.");
                        case NUMERIC -> DateUtil.isCellDateFormatted(c) ? c.getLocalDateTimeCellValue().toLocalDate().toString()
                            : Objects.equals(columns.get("ref"),i) ? formatter.formatCellValue(c).strip()
                            : BigDecimal.valueOf(c.getNumericCellValue()).stripTrailingZeros().toPlainString();
                        default -> formatter.formatCellValue(c).strip();
                    });
                }
                accept(row.getRowNum()+1,fields);
            }
        }
    }

    private void csv(InputStream in) throws IOException {
        var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8.newDecoder()));
        int row=0;
        char delimiter=0;
        for(String line;(line=reader.readLine())!=null;) {
            row++;
            if(line.isBlank()) continue;
            line=line.replace("\uFEFF","");
            if(delimiter==0) delimiter=line.contains(";")?';':',';
            var fields=new ArrayList<String>();
            var value=new StringBuilder();
            boolean quoted=false,closed=false;
            for(int i=0;i<line.length();i++) {
                char ch=line.charAt(i);
                if(ch==delimiter && !quoted) {
                    fields.add(value.toString().strip());
                    if(fields.size()>=64) throw new IllegalArgumentException("Máximo 64 columnas.");
                    value.setLength(0);
                    closed=false;
                } else if(ch=='"' && quoted && i+1<line.length() && line.charAt(i+1)=='"') {
                    value.append('"');
                    i++;
                } else if(ch=='"' && !closed && (quoted || value.isEmpty())) {
                    closed=quoted;
                    quoted=!quoted;
                } else if(ch=='"' || closed && !Character.isWhitespace(ch)) {
                    throw new IllegalArgumentException("Fila "+row+": revisá las comillas.");
                } else value.append(ch);
            }
            if(quoted) throw new IllegalArgumentException("Fila "+row+": comillas sin cerrar.");
            fields.add(value.toString().strip());
            if(width!=0 && fields.size()!=width) throw new IllegalArgumentException("Fila "+row+": revisá el separador de columnas.");
            width=fields.size();
            accept(row,fields);
        }
    }

    private int width;
    private void header(List<String> fields) {
        for(int i=0;i<fields.size();i++) {
            String key=switch(Normalizer.normalize(fields.get(i),Normalizer.Form.NFD)
                    .toLowerCase(Locale.ROOT).replaceAll("[^a-z]","")) {
                case "fecha","fechavalor","date" -> "date";
                case "referencia","ref","operacion","nrooperacion","comprobante","reference" -> "ref";
                case "importe","monto","neto","amount" -> "amount";
                case "credito","haber","abono" -> "credit";
                case "debito","debe","cargo" -> "debit";
                default -> "";
            };
            if(!key.isEmpty() && columns.put(key,i)!=null)
                throw new IllegalArgumentException("Hay columnas repetidas: "+fields.get(i));
        }
        boolean single=columns.containsKey("amount");
        if(!columns.keySet().containsAll(List.of("date","ref")) ||
           (single ? columns.size()!=3 : columns.size()!=4))
            throw new IllegalArgumentException("Se requiere Fecha, Referencia e Importe, o Fecha, Referencia, Crédito y Débito.");
    }

    private String field(List<String> fields,String key) {
        int i=columns.get(key);
        return i<fields.size()?fields.get(i):"";
    }

    private static BigDecimal money(String value) {
        if(value.isEmpty()) return BigDecimal.ZERO;
        if(value.matches("[+-]?[0-9]{1,3}(\\.[0-9]{3})+(,[0-9]{1,2})?")) value=value.replace(".","");
        if(!value.matches("[+-]?[0-9]{1,13}([.,][0-9]{1,2})?")) throw new NumberFormatException();
        return new BigDecimal(value.replace(',','.')).setScale(2);
    }

    private void accept(int row,List<String> fields) {
        if(fields.stream().allMatch(String::isBlank)) return;
        if(columns.isEmpty()) { header(fields); return; }
        if(lines.size()>=500) throw new IllegalArgumentException("Máximo 500 movimientos por archivo.");
        String ref=field(fields,"ref");
        if(ref.isBlank() || ref.length()>100 || ref.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Fila "+row+": referencia obligatoria de hasta 100 caracteres.");
        try {
            String raw=field(fields,"date");
            LocalDate date=LocalDate.parse(raw,raw.contains("/")?LOCAL:DateTimeFormatter.ISO_LOCAL_DATE);
            BigDecimal amount;
            if(columns.containsKey("amount")) amount=money(field(fields,"amount"));
            else {
                var credit=money(field(fields,"credit"));
                var debit=money(field(fields,"debit"));
                if(credit.signum()<0 || debit.signum()<0 || credit.signum()==debit.signum())
                    throw new NumberFormatException();
                amount=credit.subtract(debit);
            }
            if(amount.signum()==0) throw new NumberFormatException();
            lines.add(new Line(row,date,ref,amount));
        } catch(DateTimeException | NumberFormatException ex) {
            throw new IllegalArgumentException("Fila "+row+": revisá la fecha y el importe no nulo. Usá solo crédito o débito por fila.");
        }
    }
}
