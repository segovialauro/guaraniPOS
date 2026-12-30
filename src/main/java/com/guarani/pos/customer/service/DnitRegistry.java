package com.guarani.pos.customer.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
public class DnitRegistry {
    private static final Logger log = LoggerFactory.getLogger(DnitRegistry.class);
    private final Path cache;
    private final boolean enabled;
    private final java.util.concurrent.ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "dnit-refresh");
                thread.setDaemon(true);
                return thread;
            });
    private DnitIndex active;
    private Path current;

    public DnitRegistry(Environment env) {
        enabled = env.getProperty("dnit.enabled", Boolean.class, true);
        cache = Path.of(env.getProperty("dnit.cache", System.getProperty("user.home") + "/.guarani-pos/dnit"));
        if (!enabled) return;
        load(Path.of(env.getProperty("dnit.seed", "/app/dnit-seed")));
        for (String slot : new String[]{"a", "b"}) load(cache.resolve(slot));
    }

    private void load(Path path) {
        if (!Files.isRegularFile(path.resolve("version"))) return;
        try {
            var index = new DnitIndex(path);
            if (active == null || index.source.date().isAfter(active.source.date())
                    || (index.source.date().equals(active.source.date())
                    && Files.getLastModifiedTime(path.resolve("version")).compareTo(
                            Files.getLastModifiedTime(current.resolve("version"))) > 0)) {
                publish(path, index);
            }
        } catch (IOException | RuntimeException ex) {
            log.warn("No se pudo abrir la copia DNIT: {}", ex.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (enabled) worker.execute(this::refresh);
    }

    private void refresh() {
        int hours = 24;
        try {
            var latest = DnitIndex.latest();
            if (active != null && (latest.equals(active.source) || latest.date().isBefore(active.source.date()))) return;
            // Build in the inactive slot. Only the completed index gets a version marker.
            Path next = cache.resolve("a").equals(current) ? cache.resolve("b") : cache.resolve("a");
            Files.createDirectories(next);
            Files.deleteIfExists(next.resolve("version"));
            publish(next, DnitIndex.build(next, latest));
        } catch (IOException | RuntimeException ex) {
            hours = 1;
            log.warn("No se actualizó el padrón DNIT. Se reintentará en una hora: {}", ex.getMessage());
        } finally {
            if (!worker.isShutdown()) worker.schedule(this::refresh, hours, TimeUnit.HOURS);
        }
    }

    private synchronized void publish(Path path, DnitIndex index) {
        current = path;
        active = index;
        log.info("Padrón DNIT disponible al {}", index.source.date());
    }

    public synchronized DnitIndex.Entry lookup(String input) {
        if (active == null || input == null || !input.matches("[0-9]{3,8}[A-Z]?(-[0-9])?")) return null;
        try {
            var entry = active.find(input.split("-")[0]);
            if (entry == null || (input.contains("-") && !input.equals(entry.ruc()))) return null;
            return entry;
        } catch (IOException ex) {
            log.warn("Índice DNIT no disponible: {}", ex.getMessage());
            return null;
        }
    }

    @PreDestroy
    public void stop() {
        worker.shutdownNow();
    }
}
