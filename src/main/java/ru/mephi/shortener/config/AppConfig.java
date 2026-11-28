package ru.mephi.shortener.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.DateTimeException;
import java.util.Properties;
import java.util.Set;
import ru.mephi.shortener.core.LinkSettings;
import ru.mephi.shortener.core.ShortenerException;

public final class AppConfig {
    private static final Set<String> KEYS = Set.of("link.ttl", "cleanup.interval", "limit.default",
            "limit.max", "code.length", "code.attempts", "short.base-url", "data.path", "browser.command");
    private final LinkSettings linkSettings;
    private final Duration cleanupInterval;
    private final Path dataFile;
    private final String browserCommand;

    private AppConfig(LinkSettings linkSettings, Duration cleanupInterval, Path dataFile, String browserCommand) {
        this.linkSettings = linkSettings;
        this.cleanupInterval = cleanupInterval;
        this.dataFile = dataFile;
        this.browserCommand = browserCommand;
    }

    public static AppConfig load(Path file) {
        if (file == null) {
            throw new ShortenerException("Укажите путь к файлу конфигурации.");
        }
        Properties properties = new UniqueProperties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException exception) {
            throw new ShortenerException("Не удалось прочитать файл конфигурации.", exception);
        }
        for (String key : properties.stringPropertyNames()) {
            if (!KEYS.contains(key)) {
                throw new ShortenerException("Неизвестный параметр конфигурации: " + key + ".");
            }
        }
        for (String key : KEYS) {
            if (!properties.containsKey(key) || properties.getProperty(key).isBlank()) {
                throw new ShortenerException("Не задан параметр конфигурации: " + key + ".");
            }
        }
        Duration ttl = duration(properties, "link.ttl");
        Duration cleanup = duration(properties, "cleanup.interval");
        if (cleanup.compareTo(Duration.ofMillis(1)) < 0 || cleanup.compareTo(Duration.ofDays(1)) > 0) {
            throw new ShortenerException("cleanup.interval должен быть от PT0.001S до PT24H.");
        }
        LinkSettings settings = new LinkSettings(ttl, number(properties, "limit.default"),
                number(properties, "limit.max"), integer(properties, "code.length"),
                integer(properties, "code.attempts"), value(properties, "short.base-url"));
        Path data;
        try {
            data = file.toAbsolutePath().normalize().getParent().resolve(value(properties, "data.path")).normalize();
        } catch (IllegalArgumentException exception) {
            throw new ShortenerException("Некорректный путь data.path.", exception);
        }
        String command = value(properties, "browser.command");
        if (command.chars().anyMatch(character -> character < 32 || character == 127)) {
            throw new ShortenerException("browser.command должен содержать путь к одному исполняемому файлу либо auto.");
        }
        return new AppConfig(settings, cleanup, data, command);
    }

    private static String value(Properties properties, String key) {
        return properties.getProperty(key).strip();
    }

    private static Duration duration(Properties properties, String key) {
        try {
            Duration result = Duration.parse(value(properties, key));
            if (result.isNegative() || result.isZero()) {
                throw new IllegalArgumentException();
            }
            return result;
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw new ShortenerException("Параметр " + key + " должен быть положительным ISO-8601 интервалом, например PT24H.");
        }
    }

    private static long number(Properties properties, String key) {
        try {
            return Long.parseLong(value(properties, key));
        } catch (NumberFormatException exception) {
            throw new ShortenerException("Параметр " + key + " должен быть целым числом.");
        }
    }

    private static int integer(Properties properties, String key) {
        long result = number(properties, key);
        if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
            throw new ShortenerException("Параметр " + key + " выходит за диапазон целых чисел.");
        }
        return (int) result;
    }

    public LinkSettings getLinkSettings() {
        return linkSettings;
    }

    public Duration getCleanupInterval() {
        return cleanupInterval;
    }

    public Path getDataFile() {
        return dataFile;
    }

    public String getBrowserCommand() {
        return browserCommand;
    }

    private static final class UniqueProperties extends Properties {
        private static final long serialVersionUID = 1L;

        @Override
        public synchronized Object put(Object key, Object value) {
            if (containsKey(key)) {
                throw new ShortenerException("Параметр конфигурации указан повторно: " + key + ".");
            }
            return super.put(key, value);
        }
    }
}
