package com.guarani.pos.product.dto;

import java.util.List;

public record ProductImportResponse(
        int importedCount,
        List<Item> rows,
        String message
) {
    public record Item(int line, ProductRequest product, String error) {}
}
