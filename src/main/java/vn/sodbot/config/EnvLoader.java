package vn.sodbot.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class EnvLoader {
    private EnvLoader() {
    }

    public static String require(String name) throws IOException {
        String value = System.getenv(name);
        if (value != null && !value.isBlank()) {
            return value.trim();
        }

        for (Path path : List.of(Path.of(".env"))) {
            if (!Files.exists(path)) {
                continue;
            }
            value = readValue(path, name);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        throw new IllegalStateException(
                "Thiếu " + name + ". Hãy đặt biến môi trường hoặc thêm " + name + "=... vào .env.");
    }

    private static String readValue(Path path, String name) throws IOException {
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int separator = trimmed.indexOf('=');
            if (separator < 1 || !trimmed.substring(0, separator).trim().equals(name)) {
                continue;
            }
            String value = trimmed.substring(separator + 1).trim();
            if (value.length() >= 2
                    && ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            return value;
        }
        return null;
    }
}
