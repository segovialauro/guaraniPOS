package com.guarani.pos.product.dto;

import java.math.BigDecimal;

public record CatalogProduct(Long id, String codigo, String nombre, String categoria,
                             BigDecimal precioVenta, BigDecimal precioVentaMayorista,
                             BigDecimal cantidadMayoristaMinima, BigDecimal stockActual,
                             String unidadMedida, String codigoBarras, boolean activo) {}
