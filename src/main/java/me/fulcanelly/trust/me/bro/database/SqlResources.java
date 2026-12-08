package me.fulcanelly.trust.me.bro.database;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SqlResources {

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private SqlResources() {
    }

    public static String load(String path) {
        return CACHE.computeIfAbsent(path, SqlResources::read);
    }

    private static String read(String path) {
        try (var resource = SqlResources.class.getResourceAsStream("/sql/" + path + ".sql")) {
            if (resource == null) {
                throw new IllegalStateException("Missing SQL resource: " + path);
            }
            return "-- SQL resource: /sql/" + path + ".sql\n"
                    + new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Failed to read SQL resource: " + path, exception);
        }
    }
}
