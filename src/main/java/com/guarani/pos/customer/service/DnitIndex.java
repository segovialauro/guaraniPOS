package com.guarani.pos.customer.service;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** One sorted (RUC, offset) index per final digit. Also runs at Docker build time. */
public final class DnitIndex {
    private static final String SITE = "https://www.dnit.gov.py";
    private static final String PAGE = SITE + "/web/portal-institucional/listado-de-ruc-con-sus-equivalencias";
    private static final Pattern LINK = Pattern.compile(
            "Actualizado al\\s+(\\d{1,2}-\\d{1,2}-\\d{2,4})\\..{0,600}?href=\"(/documents/[^\"\\s]*?/ruc([0-9])\\.zip/[^\"\\s]*)\"",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    public record Entry(String nombre, String ruc, String estado, LocalDate fecha) {}
    record Source(LocalDate date, List<String> links) {}
    private final Path dir;
    final Source source;

    DnitIndex(Path dir) throws IOException {
        this.dir = dir;
        var lines = Files.readAllLines(dir.resolve("version"));
        if (lines.size() != 11) throw new IOException("Versión incompleta");
        source = new Source(LocalDate.parse(lines.get(0)), lines.subList(1, 11));
        for (int i = 0; i < 10; i++) {
            if (Files.size(dir.resolve(i + ".idx")) < 8 || Files.size(dir.resolve(i + ".dat")) == 0)
                throw new IOException("Índice incompleto");
        }
    }

    static Source latest() throws IOException {
        try (var in = download(PAGE)) {
            return parsePage(new String(in.readNBytes(2_000_000), StandardCharsets.UTF_8));
        }
    }

    static Source parsePage(String html) throws IOException {
        var matcher = LINK.matcher(html);
        var links = new String[10];
        LocalDate date = null;
        while (matcher.find()) {
            var raw = matcher.group(1);
            var published = LocalDate.parse(raw, DateTimeFormatter.ofPattern(
                    raw.split("-")[2].length() == 2 ? "d-M-uu" : "d-M-uuuu"));
            int part = Integer.parseInt(matcher.group(3));
            if (date != null && !date.equals(published)) throw new IOException("Fechas inconsistentes");
            date = published;
            links[part] = SITE + matcher.group(2);
        }
        if (Arrays.asList(links).contains(null)) throw new IOException("Faltan enlaces de la DNIT");
        return new Source(date, List.of(links));
    }

    private static InputStream download(String url) throws IOException {
        var connection = (java.net.HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(30000);
        if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
        return connection.getInputStream();
    }

    static DnitIndex build(Path dir, Source source) throws IOException {
        int total = 0;
        for (int part = 0; part < 10; part++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            try (var in = download(source.links.get(part))) {
                int count = writePart(dir, part, in);
                if (count < 100_000) throw new IOException("Archivo incompleto: " + part);
                total += count;
            }
        }
        Files.writeString(dir.resolve("version.tmp"), source.date + "\n" + String.join("\n", source.links));
        Files.move(dir.resolve("version.tmp"), dir.resolve("version"), StandardCopyOption.ATOMIC_MOVE);
        System.out.println("DNIT: " + total + " registros al " + source.date);
        return new DnitIndex(dir);
    }

    static int writePart(Path dir, int part, InputStream in) throws IOException {
        long[] offsets = new long[500_000];
        int count = 0;
        try (var zip = new ZipInputStream(new BufferedInputStream(in));
             var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dir.resolve(part + ".dat"))))) {
            var entry = zip.getNextEntry();
            if (entry == null || !entry.getName().equalsIgnoreCase("ruc" + part + ".txt"))
                throw new IOException("ZIP inesperado: " + part);
            var reader = new BufferedReader(new InputStreamReader(zip, StandardCharsets.UTF_8.newDecoder()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                if (count == offsets.length || line.length() > 1024) throw new IOException("Tamaño inesperado");
                // Names occasionally contain pipes. Read the four trailing delimiters from the right.
                int first = line.indexOf('|');
                int status = line.lastIndexOf('|', line.length() - 2);
                int previous = line.lastIndexOf('|', status - 1);
                int digit = line.lastIndexOf('|', previous - 1);
                if (first < 1 || digit <= first + 1 || previous != digit + 2 || status >= line.length() - 2
                        || !line.endsWith("|") || !Character.isDigit(line.charAt(digit + 1)))
                    throw new IOException("Formato inesperado: " + part + "/" + count);
                String base = line.substring(0, first);
                long key = key(base);
                if (key / 27 % 10 != part)
                    throw new IOException("RUC inesperado: " + part + "/" + count);
                offsets[count++] = (key << 31) | out.size();
                out.writeUTF(line.substring(first + 1, digit).trim());
                out.writeUTF(base + "-" + line.charAt(digit + 1));
                out.writeUTF(line.substring(status + 1, line.length() - 1).trim());
            }
            if (zip.getNextEntry() != null) throw new IOException("ZIP con entradas adicionales");
        }
        Arrays.sort(offsets, 0, count);
        try (var index = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dir.resolve(part + ".idx"))))) {
            for (int i = 0; i < count; i++) index.writeLong(offsets[i]);
        }
        return count;
    }

    // Reserve a distinct key for each optional suffix, keeping the numeric base for partitioning.
    private static long key(String base) throws IOException {
        char end = base.charAt(base.length() - 1);
        int suffix = end >= 'A' && end <= 'Z' ? end - 'A' + 1 : 0;
        int length = base.length() - (suffix == 0 ? 0 : 1);
        if (length < 3 || length > 8) throw new IOException("Longitud inesperada");
        long value = 0;
        for (int i = 0; i < length; i++) {
            int digit = base.charAt(i) - '0';
            if (digit < 0 || digit > 9) throw new IOException("Número inesperado");
            value = value * 10 + digit;
        }
        return value * 27 + suffix;
    }

    Entry find(String base) throws IOException {
        long number = key(base);
        int part = (int) (number / 27 % 10);
        try (var index = new RandomAccessFile(dir.resolve(part + ".idx").toFile(), "r")) {
            long low = 0, high = index.length() / 8 - 1;
            while (low <= high) {
                long mid = (low + high) / 2;
                index.seek(mid * 8);
                long packed = index.readLong();
                long key = packed >>> 31;
                if (key < number) low = mid + 1;
                else if (key > number) high = mid - 1;
                else {
                    try (var data = new RandomAccessFile(dir.resolve(part + ".dat").toFile(), "r")) {
                        data.seek(packed & 0x7fffffffL);
                        return new Entry(data.readUTF(), data.readUTF(), data.readUTF(), source.date);
                    }
                }
            }
        }
        return null;
    }

    public static void main(String[] args) throws IOException {
        build(Files.createDirectories(Path.of(args[0])), latest());
    }
}
