package com.guarani.pos.customer.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;

import static org.assertj.core.api.Assertions.*;

class DnitIndexTest {
    @TempDir Path cache;

    @Test
    void requiresTenConsistentLinks() throws Exception {
        StringBuilder page = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            page.append("Actualizado al 1-12-26. <a href=\"/documents/1/ruc").append(i).append(".zip/test\">");
        }
        assertThat(DnitIndex.parsePage(page.toString()).date().toString()).isEqualTo("2026-12-01");
        assertThatThrownBy(() -> DnitIndex.parsePage(page.toString().replace("ruc0", "ruc1")))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> DnitIndex.parsePage(page.toString().replaceFirst("1-12", "1-11")))
                .isInstanceOf(IOException.class);
    }

    @Test
    void usesOnlyCompleteCopiesAndMatchesExactNumbers() throws Exception {
        Path dir = Files.createDirectory(cache.resolve("a"));
        for (int i = 0; i < 10; i++) {
            var bytes = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("ruc" + i + ".txt"));
                String rows = "9999999" + i + "|Comercial|7||ACTIVO|\n123" + i
                        + "A|Prueba|2||CANCELADO|\n123" + i + "|Ñandú | SA|9||ACTIVO|\n";
                zip.write(rows.getBytes(StandardCharsets.UTF_8));
            }
            DnitIndex.writePart(dir, i, new ByteArrayInputStream(bytes.toByteArray()));
        }
        Files.writeString(dir.resolve("version"), "2026-12-01" + "\nurl".repeat(10));
        Files.writeString(Files.createDirectory(cache.resolve("b")).resolve("version"), "2027-01-01" + "\nurl".repeat(10));
        var registry = new DnitRegistry(new MockEnvironment().withProperty("dnit.cache", cache.toString())
                .withProperty("dnit.seed", cache.resolve("empty").toString()));
        assertThat(registry.lookup("1234-9").nombre()).isEqualTo("Ñandú | SA");
        assertThat(registry.lookup("1234A").estado()).isEqualTo("CANCELADO");
        assertThat(registry.lookup("99999999").nombre()).isEqualTo("Comercial");
        assertThat(registry.lookup("1234-8")).isNull();
        assertThat(registry.lookup("123")).isNull();
        assertThat(registry.lookup("Juan")).isNull();
        registry.stop();
    }
}
