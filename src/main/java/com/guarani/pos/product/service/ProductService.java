package com.guarani.pos.product.service;

import com.guarani.pos.company.model.Company;
import com.guarani.pos.company.repository.CompanyRepository;
import com.guarani.pos.product.dto.ProductImportResponse;
import com.guarani.pos.product.dto.ProductRequest;
import com.guarani.pos.product.dto.ProductResponse;
import com.guarani.pos.product.model.Product;
import com.guarani.pos.product.repository.ProductRepository;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import com.guarani.pos.audit.AdminAlerts.Rule;
import com.guarani.pos.audit.ActionLog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import jakarta.validation.Validator;
import com.guarani.pos.security.SecurityUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import com.guarani.pos.product.dto.ProductImportResponse.Item;

@Service
public class ProductService {
    private final ActionLog audit;
    private static final String[] COLUMNS = {"codigo", "nombre", "descripcion", "categoria", "precioCosto",
            "precioVenta", "precioVentaMayorista", "cantidadMayoristaMinima", "stockActual", "stockMinimo",
            "unidadMedida", "vatType", "codigoBarras", "activo"};
    private final Validator validator;
    private final JdbcTemplate db;

    private final ProductRepository productRepository;
    private final CompanyRepository companyRepository;

    public ProductService(ActionLog audit, ProductRepository productRepository,
                          CompanyRepository companyRepository, Validator validator, JdbcTemplate db) {
        this.audit = audit;
        this.db = db;
        this.validator = validator;
        this.productRepository = productRepository;
        this.companyRepository = companyRepository;
    }

    @Transactional(readOnly = true)
    public List<com.guarani.pos.product.dto.CatalogProduct> catalog(Long companyId, String q) {
        return productRepository.catalog(companyId, q.strip());
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> findAll(Long companyId, String q) {
        List<Product> products = (q == null || q.isBlank())
                ? productRepository.findByCompanyIdOrderByNombreAsc(companyId)
                : productRepository.findByCompanyIdAndNombreContainingIgnoreCaseOrderByNombreAsc(companyId, q.trim());

        return products.stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ProductResponse findById(Long companyId, Long id) {
        Product product = productRepository.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado."));
        return toResponse(product);
    }

    @Transactional
    public ProductResponse create(Long companyId, ProductRequest request) {
        companyRepository.lockForOperations(companyId);

        if (productRepository.existsByCompanyIdAndCodigoIgnoreCase(companyId, request.codigo())) {
            throw new IllegalArgumentException("Ya existe un producto con ese código.");
        }

        validateUniqueBarcode(companyId, trimToNull(request.codigoBarras()), null);

        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new IllegalArgumentException("Empresa no encontrada."));

        Product product = new Product();
        product.setCompany(company);
        product.setStockActual(request.stockActual());
        apply(product, request);

        product = productRepository.save(product);

        product.setQrContenido("http://localhost:4200/productos/" + product.getId() + "/qr-view");
        product = productRepository.save(product);

        return toResponse(product);      
    }

    @Transactional
    public ProductResponse update(Long companyId, Long id, ProductRequest request) {
        companyRepository.lockForOperations(companyId);
        Product product = productRepository.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado."));

        if (productRepository.existsByCompanyIdAndCodigoIgnoreCaseAndIdNot(companyId, request.codigo(), id)) {
            throw new IllegalArgumentException("Ya existe otro producto con ese código.");
        }

        validateUniqueBarcode(companyId, trimToNull(request.codigoBarras()), id);

        String before = prices(product);
        var oldPrice = product.getPrecioVenta();
        boolean active = product.isActivo();
        apply(product, request);

        if (product.getQrContenido() == null || product.getQrContenido().isBlank()) {
            product.setQrContenido("http://localhost:4200/productos/" + product.getId() + "/qr-view");
        }

        if (!before.equals(prices(product))) {
            long userId = SecurityUtils.getCurrentUserId();
            long action = audit.record(companyId, userId, "Cambio de precio", ref(product),
                    before, prices(product), null);
            if (oldPrice != null && product.getPrecioVenta() != null) {
                audit.check(companyId, userId, action, Rule.PRECIO, product.getPrecioVenta().subtract(oldPrice), oldPrice);
            }
        }
        logStatus(product, companyId, active);
        return toResponse(productRepository.save(product));
    }

    
    @Transactional(readOnly = true)
    public ProductResponse findByBarcode(Long companyId, String barcode) {
        Product product = productRepository.findByCompanyIdAndCodigoBarras(companyId, barcode)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado."));

        return toResponse(product);
    }

    @Transactional
    public void changeStatus(Long companyId, Long id, boolean active) {
        companyRepository.lockForOperations(companyId);
        Product product = productRepository.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new IllegalArgumentException("Producto no encontrado."));
        boolean previous = product.isActivo();
        product.setActivo(active);
        logStatus(product, companyId, previous);
        productRepository.save(product);
    }

    @Transactional(readOnly = true)
    public byte[] exportExcelTemplate() {
        try (Workbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Productos");

            Row header = sheet.createRow(0);
            String[] columns = COLUMNS;

            CellStyle headerStyle = workbook.createCellStyle();
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);

            for (int i = 0; i < columns.length; i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(columns[i]);
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(i, Math.max(18, columns[i].length() + 4) * 256);
            }

            sheet.createFreezePane(0, 1);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            sheet.setDefaultColumnStyle(0, text);
            sheet.setDefaultColumnStyle(12, text);
            Sheet example = workbook.createSheet("Ejemplo - no se importa");
            Row titles = example.createRow(0);
            for (int i = 0; i < columns.length; i++) {
                titles.createCell(i).setCellValue(columns[i]);
                example.setColumnWidth(i, sheet.getColumnWidth(i));
            }
            Row sample = example.createRow(1);
            sample.createCell(0).setCellValue("PEL-001");
            sample.createCell(1).setCellValue("Pelota clasica");
            sample.createCell(2).setCellValue("Producto de ejemplo");
            sample.createCell(3).setCellValue("DEPORTES");
            sample.createCell(4).setCellValue(15000);
            sample.createCell(5).setCellValue(25000);
            sample.createCell(6).setCellValue(20000);
            sample.createCell(7).setCellValue(3);
            sample.createCell(8).setCellValue(20);
            sample.createCell(9).setCellValue(5);
            sample.createCell(10).setCellValue("UNIDAD");
            sample.createCell(11).setCellValue("IVA_10");
            sample.createCell(12).setCellValue("1234567890123");
            sample.createCell(13).setCellValue("true");

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo generar la plantilla Excel de productos.", e);
        }
    }

    @Transactional
    public ProductImportResponse importFromExcel(Long companyId, Long userId, MultipartFile file, boolean confirm) {
        if (file == null || file.isEmpty() || file.getSize() > 1024 * 1024) {
            throw new IllegalArgumentException("Seleccioná un Excel de hasta 1 MB.");
        }
        List<Item> rows = readWorkbook(file);
        // Recheck the catalog under the same lock used by manual product creation.
        if (confirm && companyRepository.lockForOperations(companyId) == null) {
            throw new IllegalArgumentException("Empresa no encontrada.");
        }
        Set<String> codes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> barcodes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (var key : productRepository.findAllByCompanyId(companyId)) {
            codes.add(key.getCodigo().strip());
            if (key.getCodigoBarras() != null) barcodes.add(key.getCodigoBarras().strip());
        }
        rows.replaceAll(item -> {
            if (item.error() != null) return item;
            var p = item.product();
            if (!codes.add(p.codigo())) return new Item(item.line(), p, "Código repetido en el archivo o catálogo.");
            if (p.codigoBarras() != null && !barcodes.add(p.codigoBarras())) {
                return new Item(item.line(), p, "Código de barras repetido en el archivo o catálogo.");
            }
            return item;
        });
        if (rows.stream().anyMatch(row -> row.error() != null)) {
            return new ProductImportResponse(0, rows, "Corregí las filas marcadas y volvé a subir el archivo.");
        }
        if (!confirm) return new ProductImportResponse(0, rows, "Revisá los datos antes de confirmar.");

        // Allocate the ID and build the same QR as manual creation without a second round trip.
        db.batchUpdate("""
                insert into producto (id, empresa_id, codigo, nombre, descripcion, categoria, precio_costo,
                    precio_venta, precio_venta_mayorista, cantidad_mayorista_minima, stock_actual,
                    stock_minimo, unidad_medida, vat_type, codigo_barras, activo, qr_contenido)
                select id, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                    'http://localhost:4200/productos/' || id || '/qr-view'
                from (select nextval(pg_get_serial_sequence('producto','id')) as id) ids
                """, rows, 100, (ps, item) -> {
            var p = item.product();
            ps.setLong(1, companyId);
            ps.setString(2, p.codigo());
            ps.setString(3, p.nombre());
            ps.setString(4, p.descripcion());
            ps.setString(5, p.categoria());
            ps.setBigDecimal(6, p.precioCosto());
            ps.setBigDecimal(7, p.precioVenta());
            ps.setBigDecimal(8, p.precioVentaMayorista());
            ps.setBigDecimal(9, p.cantidadMayoristaMinima());
            ps.setBigDecimal(10, p.stockActual());
            ps.setBigDecimal(11, p.stockMinimo());
            ps.setString(12, p.unidadMedida());
            ps.setString(13, p.vatType());
            ps.setString(14, p.codigoBarras());
            ps.setBoolean(15, p.activo());
        });
        audit.record(companyId, userId, "Importación de productos", "Excel",
                null, "Productos: " + rows.size(), null);
        return new ProductImportResponse(rows.size(), List.of(), "Productos importados: " + rows.size() + ".");
    }

    private List<Item> readWorkbook(MultipartFile file) {
        try (var input = file.getInputStream(); Workbook workbook = WorkbookFactory.create(input)) {
            Sheet sheet = workbook.getSheet("Productos");
            if (sheet == null || sheet.getRow(0) == null) {
                throw new IllegalArgumentException("Usá la hoja Productos de la plantilla.");
            }
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            for (int i = 0; i < COLUMNS.length; i++) {
                if (!COLUMNS[i].equalsIgnoreCase(readCell(sheet.getRow(0), i, formatter))) {
                    throw new IllegalArgumentException("Columna " + (i + 1) + ": se esperaba " + COLUMNS[i] + ".");
                }
            }
            List<Item> rows = new ArrayList<>();
            for (Row row : sheet) {
                if (row.getRowNum() == 0 || isRowEmpty(row, formatter)) continue;
                if (rows.size() >= 500) throw new IllegalArgumentException("Importá hasta 500 productos por archivo.");
                ProductRequest p = null;
                try {
                    for (Cell cell : row) {
                        if (cell.getCellType() == CellType.FORMULA || cell.getCellType() == CellType.ERROR) {
                            throw new IllegalArgumentException("Usá valores, sin fórmulas ni errores de Excel.");
                        }
                    }
                    p = new ProductRequest(readCell(row, 0, formatter), readCell(row, 1, formatter),
                            trimToNull(readCell(row, 2, formatter)), trimToNull(readCell(row, 3, formatter)),
                            readDecimal(row, 4, formatter, true), readDecimal(row, 5, formatter, true),
                            readDecimal(row, 6, formatter, false), readDecimal(row, 7, formatter, false),
                            readDecimal(row, 8, formatter, true), readDecimal(row, 9, formatter, true),
                            defaultIfBlank(readCell(row, 10, formatter), "UNIDAD"),
                            normalizeVatType(defaultIfBlank(readCell(row, 11, formatter), "IVA_10")),
                            trimToNull(readCell(row, 12, formatter)), readBoolean(row, 13, formatter));
                    var errors = validator.validate(p);
                    if (!errors.isEmpty()) {
                        throw new IllegalArgumentException("Revisá: " + String.join(", ", errors.stream()
                                .map(e -> e.getPropertyPath().toString()).sorted().toList()) + ".");
                    }
                    validateWholesalePricing(p);
                    rows.add(new Item(row.getRowNum() + 1, p, null));
                } catch (IllegalArgumentException ex) {
                    rows.add(new Item(row.getRowNum() + 1, p, ex.getMessage()));
                }
            }
            if (rows.isEmpty()) throw new IllegalArgumentException("La hoja Productos está vacía.");
            return rows;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new IllegalArgumentException("No se pudo abrir el archivo. Usá una plantilla Excel sin contraseña.", ex);
        }
    }

    private static String ref(Product product) {
        return product.getCodigo() + " · " + product.getNombre() + " (#" + product.getId() + ")";
    }

    private static String price(java.math.BigDecimal value) {
        return value == null ? "Sin definir" : value.stripTrailingZeros().toPlainString();
    }

    private static String prices(Product product) {
        return "Venta: " + price(product.getPrecioVenta()) + " · Costo: " + price(product.getPrecioCosto())
                + " · Mayorista: " + price(product.getPrecioVentaMayorista());
    }

    private void logStatus(Product product, Long companyId, boolean previous) {
        if (product.isActivo() != previous) {
            audit.record(companyId, SecurityUtils.getCurrentUserId(), "Estado de producto", ref(product),
                    previous ? "Activo" : "Inactivo", previous ? "Inactivo" : "Activo", null);
        }
    }

    private void apply(Product product, ProductRequest request) {
        validateWholesalePricing(request);
        product.setCodigo(request.codigo().trim());
        product.setNombre(request.nombre().trim());
        product.setDescripcion(request.descripcion());
        product.setCategoria(request.categoria());
        product.setPrecioCosto(request.precioCosto());
        product.setPrecioVenta(request.precioVenta());
        product.setPrecioVentaMayorista(normalizeOptionalPositive(request.precioVentaMayorista()));
        product.setCantidadMayoristaMinima(normalizeOptionalPositive(request.cantidadMayoristaMinima()));
        product.setStockMinimo(request.stockMinimo());
        product.setUnidadMedida(request.unidadMedida().trim());
        product.setVatType(normalizeVatType(request.vatType()));
        product.setActivo(request.activo());
        product.setCodigoBarras(trimToNull(request.codigoBarras()));
    }

    private void validateUniqueBarcode(Long companyId, String codigoBarras, Long currentId) {
        if (codigoBarras == null) {
            return;
        }

        boolean exists = currentId == null
                ? productRepository.existsByCompanyIdAndCodigoBarrasIgnoreCase(companyId, codigoBarras)
                : productRepository.existsByCompanyIdAndCodigoBarrasIgnoreCaseAndIdNot(companyId, codigoBarras, currentId);

        if (exists) {
            throw new IllegalArgumentException("Ya existe un producto con ese código de barras.");
        }
    }

    private ProductResponse toResponse(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getCodigo(),
                product.getNombre(),
                product.getDescripcion(),
                product.getCategoria(),
                product.getPrecioCosto(),
                product.getPrecioVenta(),
                product.getPrecioVentaMayorista(),
                product.getCantidadMayoristaMinima(),
                product.getStockActual(),
                product.getStockMinimo(),
                product.getUnidadMedida(),
                product.getVatType(),
                product.isActivo(),
                product.getQrContenido(),
                product.getCodigoBarras()
        );
    }

    private String readCell(Row row, int index, DataFormatter formatter) {
        Cell cell = row.getCell(index);
        if (cell == null) return "";
        if ((index == 0 || index == 12) && cell.getCellType() == CellType.NUMERIC
                && "General".equalsIgnoreCase(cell.getCellStyle().getDataFormatString())) {
            return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
        }
        return formatter.formatCellValue(cell).trim();
    }

    private BigDecimal readDecimal(Row row, int index, DataFormatter formatter, boolean required) {
        Cell cell = row.getCell(index);
        String raw = readCell(row, index, formatter);
        if (raw.isBlank() && !required) return null;
        BigDecimal value = null;
        if (cell != null && cell.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) {
            value = BigDecimal.valueOf(cell.getNumericCellValue());
        } else if (raw.matches("[0-9]+([.,][0-9]{1,2})?")) {
            value = new BigDecimal(raw.replace(',', '.'));
        } else if (raw.matches("[0-9]{1,3}([.][0-9]{3})+(,[0-9]{1,2})?")) {
            value = new BigDecimal(raw.replace(".", "").replace(',', '.'));
        }
        if (value == null || value.stripTrailingZeros().scale() > 2 || value.abs().compareTo(BigDecimal.TEN.pow(13)) >= 0) {
            throw new IllegalArgumentException("Revisá " + COLUMNS[index] + ": número de hasta 13 enteros y 2 decimales.");
        }
        return value;
    }

    private boolean readBoolean(Row row, int index, DataFormatter formatter) {
        return switch (readCell(row, index, formatter).toLowerCase(Locale.ROOT)) {
            case "", "true", "1", "si", "sí", "verdadero" -> true;
            case "false", "0", "no", "falso" -> false;
            default -> throw new IllegalArgumentException("En activo indicá sí o no.");
        };
    }

    private boolean isRowEmpty(Row row, DataFormatter formatter) {
        for (int i = 0; i <= 13; i++) {
            if (!readCell(row, i, formatter).isBlank()) {
                return false;
            }
        }
        return true;
    }

    private String defaultIfBlank(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String normalizeVatType(String vatType) {
        String normalized = vatType == null ? "" : vatType.trim().toUpperCase();
        return switch (normalized) {
            case "IVA_10", "IVA_5", "EXENTO" -> normalized;
            default -> throw new IllegalArgumentException("Tipo de IVA inv\u00e1lido.");
        };
    }

    private void validateWholesalePricing(ProductRequest request) {
        boolean hasWholesalePrice = request.precioVentaMayorista() != null
                && request.precioVentaMayorista().compareTo(java.math.BigDecimal.ZERO) > 0;
        boolean hasWholesaleQuantity = request.cantidadMayoristaMinima() != null
                && request.cantidadMayoristaMinima().compareTo(java.math.BigDecimal.ZERO) > 0;

        if (!hasWholesalePrice && !hasWholesaleQuantity) {
            return;
        }

        if (!hasWholesalePrice) {
            throw new IllegalArgumentException("Debe completar el precio venta 2 para usar precio mayorista.");
        }

        if (!hasWholesaleQuantity || request.cantidadMayoristaMinima().compareTo(java.math.BigDecimal.valueOf(2)) < 0) {
            throw new IllegalArgumentException("La cantidad mayorista debe ser al menos 2 unidades.");
        }

        if (request.precioVentaMayorista().compareTo(request.precioVenta()) >= 0) {
            throw new IllegalArgumentException("El precio venta 2 debe ser menor al precio de venta principal.");
        }
    }

    private java.math.BigDecimal normalizeOptionalPositive(java.math.BigDecimal value) {
        if (value == null || value.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            return null;
        }
        return value;
    }
}
