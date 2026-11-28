package ru.mephi.shortener.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import ru.mephi.shortener.core.ShortenerException;

class AppConfigTest {
    private static final String VALID_CONFIG = String.join("\n",
            "link.ttl=PT24H",
            "cleanup.interval=PT1S",
            "limit.default=10",
            "limit.max=1000000",
            "code.length=8",
            "code.attempts=100",
            "short.base-url=https://short.example/",
            "data.path=../data/links.json",
            "browser.command=auto", "");

    @TempDir
    Path directory;

    @Test
    void loadsEverySettingFromTheFile() throws IOException {
        AppConfig config = AppConfig.load(writeConfig(VALID_CONFIG));

        assertEquals(Duration.ofHours(24), config.getLinkSettings().getTtl());
        assertEquals(Duration.ofSeconds(1), config.getCleanupInterval());
        assertEquals(10, config.getLinkSettings().getDefaultLimit());
        assertEquals(1_000_000, config.getLinkSettings().getMaxLimit());
        assertEquals(8, config.getLinkSettings().getCodeLength());
        assertEquals(100, config.getLinkSettings().getGenerationAttempts());
        assertEquals("https://short.example/", config.getLinkSettings().getBaseUrl());
        assertEquals("auto", config.getBrowserCommand());
    }

    @Test
    void resolvesDataPathRelativeToTheConfigDirectory() throws IOException {
        AppConfig config = AppConfig.load(writeConfig(VALID_CONFIG));

        assertEquals(directory.resolve("data/links.json"), config.getDataFile());
    }

    @Test
    void acceptsAnAbsoluteDataPath() throws IOException {
        Path target = directory.resolve("elsewhere/links.json");
        String content = VALID_CONFIG.replace("data.path=../data/links.json", "data.path=" + target);

        assertEquals(target, AppConfig.load(writeConfig(content)).getDataFile());
    }

    @Test
    void preservesSpacesInsideAnExecutablePath() throws IOException {
        String content = VALID_CONFIG.replace("browser.command=auto", "browser.command=/opt/my browser/browser");

        assertEquals("/opt/my browser/browser", AppConfig.load(writeConfig(content)).getBrowserCommand());
    }

    @Test
    void missingFileDoesNotSilentlyLoadDefaults() {
        assertThrows(ShortenerException.class, () -> AppConfig.load(directory.resolve("missing.properties")));
    }

    @Test
    void rejectsUnknownProperties() throws IOException {
        Path file = writeConfig(VALID_CONFIG + "link.typo=PT1H\n");

        ShortenerException exception = assertThrows(ShortenerException.class, () -> AppConfig.load(file));
        assertTrue(exception.getMessage().contains("link.typo"));
    }

    @Test
    void rejectsDuplicateProperties() throws IOException {
        Path file = writeConfig(VALID_CONFIG + "limit.default=20\n");

        assertThrows(ShortenerException.class, () -> AppConfig.load(file));
    }

    @Test
    void rejectsMissingRequiredProperties() throws IOException {
        Path file = writeConfig(VALID_CONFIG.replace("link.ttl=PT24H\n", ""));

        ShortenerException exception = assertThrows(ShortenerException.class, () -> AppConfig.load(file));
        assertTrue(exception.getMessage().contains("link.ttl"));
    }

    @ParameterizedTest(name = "Некорректная настройка: {0}")
    @MethodSource("invalidSettings")
    void rejectsInvalidSettings(String original, String replacement) throws IOException {
        Path file = writeConfig(VALID_CONFIG.replace(original, replacement));

        assertThrows(ShortenerException.class, () -> AppConfig.load(file));
    }

    static Stream<Arguments> invalidSettings() {
        return Stream.of(
                Arguments.of("link.ttl=PT24H", "link.ttl="),
                Arguments.of("link.ttl=PT24H", "link.ttl=one day"),
                Arguments.of("link.ttl=PT24H", "link.ttl=PT0S"),
                Arguments.of("link.ttl=PT24H", "link.ttl=-PT1S"),
                Arguments.of("link.ttl=PT24H", "link.ttl=P3651D"),
                Arguments.of("cleanup.interval=PT1S", "cleanup.interval=PT0.0001S"),
                Arguments.of("cleanup.interval=PT1S", "cleanup.interval=P2D"),
                Arguments.of("cleanup.interval=PT1S", "cleanup.interval=broken"),
                Arguments.of("limit.default=10", "limit.default=0"),
                Arguments.of("limit.default=10", "limit.default=-1"),
                Arguments.of("limit.default=10", "limit.default=1.5"),
                Arguments.of("limit.max=1000000", "limit.max=5"),
                Arguments.of("limit.max=1000000", "limit.max=1000000001"),
                Arguments.of("limit.max=1000000", "limit.max=9223372036854775808"),
                Arguments.of("code.length=8", "code.length=3"),
                Arguments.of("code.length=8", "code.length=33"),
                Arguments.of("code.length=8", "code.length=2147483648"),
                Arguments.of("code.attempts=100", "code.attempts=0"),
                Arguments.of("code.attempts=100", "code.attempts=10001"),
                Arguments.of("short.base-url=https://short.example/", "short.base-url=https://short.example"),
                Arguments.of("short.base-url=https://short.example/", "short.base-url=javascript:alert(1)"),
                Arguments.of("short.base-url=https://short.example/", "short.base-url=https://short.example/?q=1"),
                Arguments.of("data.path=../data/links.json", "data.path= "),
                Arguments.of("browser.command=auto", "browser.command= "),
                Arguments.of("browser.command=auto", "browser.command=bad\\ncommand")
        );
    }

    private Path writeConfig(String content) throws IOException {
        Path file = directory.resolve("config/application.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
    }
}
