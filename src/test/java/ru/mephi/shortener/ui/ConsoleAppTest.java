package ru.mephi.shortener.ui;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.mephi.shortener.core.BrowserOpener;
import ru.mephi.shortener.core.CodeGenerator;
import ru.mephi.shortener.core.LinkRepository;
import ru.mephi.shortener.core.LinkService;
import ru.mephi.shortener.core.LinkSettings;
import ru.mephi.shortener.core.LinkState;
import ru.mephi.shortener.core.ShortLink;
import ru.mephi.shortener.core.ShortenerException;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleAppTest {
    private MemoryRepository repository;
    private RecordingBrowser browser;
    private AdjustableClock clock;
    private CodeGenerator generator;
    private LinkSettings settings;
    private LinkService service;

    @BeforeEach
    void setUp() {
        repository = new MemoryRepository();
        browser = new RecordingBrowser();
        clock = new AdjustableClock(Instant.parse("2026-11-19T00:00:00Z"));
        AtomicInteger sequence = new AtomicInteger();
        generator = length -> String.format(Locale.ROOT, "%0" + length + "d", sequence.incrementAndGet());
        settings = new LinkSettings(Duration.ofHours(24), 10, 1000, 8, 100, "https://short.example/");
        service = new LinkService(repository, generator, browser, clock, settings);
    }

    @Test
    void showsHelpAndExitsOnEndOfInputWithoutCreatingAUser() {
        String output = run("help\n");

        assertTrue(output.contains("create <URL> [лимит]"));
        assertTrue(output.contains("set-limit"));
        assertTrue(output.contains("new-user"));
        assertTrue(output.contains("notifications"));
        assertTrue(output.contains("Работа завершена."));
        assertTrue(service.currentUser().isEmpty());
    }

    @Test
    void exitsOnEmptyInput() {
        assertTrue(run("").contains("Работа завершена."));
        assertTrue(service.currentUser().isEmpty());
    }

    @Test
    void explainsEmptyCommandsAndContinues() {
        String output = run("  \n\thelp\nexit\n");

        assertTrue(output.contains("Введите команду. Список команд: help."));
        assertTrue(output.contains("create <URL> [лимит]"));
    }

    @Test
    void createsALinkWithDefaultLimitAndDisplaysItsOwner() {
        String output = run("create https://example.org/article\nexit\n");
        ShortLink link = service.info("00000001");

        assertEquals(10, link.getLimit());
        assertEquals(URI.create("https://example.org/article"), link.getUrl());
        assertTrue(output.contains("Ссылка создана: https://short.example/00000001"));
        assertTrue(output.contains("Текущий UUID: " + link.getOwnerId()));
        assertTrue(output.contains("Переходы: 0/10"));
    }

    @Test
    void createsWithExplicitLimitAndListsOwnedLinks() {
        String output = run("create https://example.org/one 2\ncreate https://example.org/two 3\nlist\nexit\n");

        assertEquals(2, service.list().size());
        assertEquals(2, service.info("00000001").getLimit());
        assertEquals(3, service.info("00000002").getLimit());
        assertTrue(output.contains("Ссылки текущего пользователя:"));
        assertTrue(output.contains("https://short.example/00000002 -> https://example.org/two"));
    }

    @Test
    void opensByCommandAndByBareShortUrl() {
        service.create("https://example.org/article", 3L);

        String output = run("open 00000001\nhttps://short.example/00000001\nexit\n");

        assertEquals(2, browser.opened.size());
        assertEquals(2, service.info("00000001").getVisits());
        assertTrue(output.contains("Переходы: 2/3"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "unknown", "create", "create https://example.org 1 extra", "open", "open code extra",
            "list extra", "info", "set-limit code", "set-limit code abc", "set-url code", "delete",
            "user extra", "use", "new-user extra", "notifications extra", "help extra", "exit extra"
    })
    void reportsInvalidCommandsAndKeepsAcceptingInput(String command) {
        String output = run(command + "\nhelp\nexit\n");

        assertTrue(output.contains("Ошибка:"));
        assertTrue(output.contains("create <URL> [лимит]"));
        assertTrue(output.contains("Работа завершена."));
        assertTrue(service.currentUser().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "create invalid", "create file:///tmp/secret", "create https://example.org 0",
            "create https://example.org -1", "create https://example.org 1001",
            "create https://example.org abc", "create https://example.org 9223372036854775808"
    })
    void invalidCreationDoesNotGenerateAUser(String command) {
        String output = run(command + "\nexit\n");

        assertTrue(output.contains("Ошибка:"));
        assertTrue(service.currentUser().isEmpty());
        assertTrue(repository.state.getUsers().isEmpty());
    }

    @Test
    void startsWithThePreviouslySavedUser() {
        UUID owner = service.create("https://example.org/one", null).getOwnerId();
        service = new LinkService(repository, generator, browser, clock, settings);

        assertTrue(run("exit\n").contains("Текущий UUID: " + owner));
    }

    @Test
    void newUserClearsSelectionWithoutGeneratingAnIdentifier() {
        service.create("https://example.org/one", null);

        String output = run("new-user\nuser\nexit\n");

        assertTrue(service.currentUser().isEmpty());
        assertEquals(1, repository.state.getUsers().size());
        assertTrue(output.contains("UUID появится после первой успешной команды create"));
        assertTrue(output.contains("Пользователь не выбран."));
    }

    @Test
    void switchesToAKnownUser() {
        UUID owner = service.create("https://example.org/one", null).getOwnerId();
        service.newUser();

        String output = run("use " + owner + "\nuser\nexit\n");

        assertEquals(owner, service.currentUser().orElseThrow());
        assertTrue(output.contains("Текущий UUID: " + owner));
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "11111111-1111-1111-1111-111111111111"})
    void rejectsAnInvalidOrUnknownUserWithoutChangingSelection(String value) {
        UUID owner = service.create("https://example.org/one", null).getOwnerId();

        String output = run("use " + value + "\nexit\n");

        assertTrue(output.contains("Ошибка:"));
        assertEquals(owner, service.currentUser().orElseThrow());
        assertFalse(output.contains(value));
    }

    @Test
    void doesNotExposeAnotherOwnersLinkOrIdentifierThroughManagementErrors() {
        ShortLink first = service.create("https://example.org/private-owner-link", null);
        service.newUser();
        service.create("https://example.org/my-link", null);

        String output = run("info 00000001\nset-limit 00000001 20\n"
                + "set-url 00000001 https://example.org/changed\ndelete 00000001\nlist\nexit\n");

        assertTrue(output.contains("Нет доступа"));
        assertFalse(output.contains(first.getOwnerId().toString()));
        assertFalse(output.contains(first.getUrl().toString()));
        assertTrue(output.contains("https://example.org/my-link"));
        service.useUser(first.getOwnerId().toString());
        assertEquals(first.getUrl(), service.info(first.getCode()).getUrl());
        assertEquals(10, service.info(first.getCode()).getLimit());
    }

    @Test
    void raisesAnExhaustedLimitWithoutResettingVisitsOrLifetime() {
        ShortLink original = service.create("https://example.org/one", 1L);
        service.open(original.getCode());

        String output = run("set-limit 00000001 3\nopen 00000001\ninfo 00000001\nexit\n");
        ShortLink updated = service.info(original.getCode());

        assertEquals(3, updated.getLimit());
        assertEquals(2, updated.getVisits());
        assertEquals(original.getExpiresAt(), updated.getExpiresAt());
        assertTrue(output.contains("Счётчик переходов сохранён."));
        assertTrue(output.contains("Переходы: 2/3"));
    }

    @Test
    void changesTheDestinationWithoutResettingUsageOrLifetime() {
        ShortLink original = service.create("https://example.org/one", 3L);
        service.open(original.getCode());

        String output = run("set-url 00000001 https://example.org/two\nopen 00000001\nexit\n");
        ShortLink updated = service.info(original.getCode());

        assertEquals(URI.create("https://example.org/two"), browser.opened.get(1));
        assertEquals(2, updated.getVisits());
        assertEquals(original.getExpiresAt(), updated.getExpiresAt());
        assertTrue(output.contains("Адрес назначения изменён."));
    }

    @Test
    void deletesAnOwnedLinkAndKeepsTheConsoleRunning() {
        service.create("https://example.org/one", null);

        String output = run("delete 00000001\ninfo 00000001\nlist\nexit\n");

        assertTrue(service.list().isEmpty());
        assertTrue(output.contains("Ссылка удалена."));
        assertTrue(output.contains("Ошибка:"));
        assertTrue(output.contains("нет действующих ссылок"));
        assertTrue(output.contains("Работа завершена."));
    }

    @Test
    void deliversLimitNotificationsBeforeTheNextPromptOnlyOnce() {
        service.create("https://example.org/one", 1L);

        String output = run("open 00000001\nnotifications\nexit\n");

        assertEquals(1, occurrences(output, "Уведомление:"));
        assertTrue(output.indexOf("Уведомление:") < output.indexOf("Новых уведомлений нет."));
        assertTrue(service.drainNotifications().isEmpty());
    }

    @Test
    void deliversExpiryNotificationsAtStartupWithoutOpeningABrowser() {
        service.create("https://example.org/one", null);
        clock.advance(Duration.ofHours(24));
        service.cleanupExpired();

        String output = run("notifications\nexit\n");

        assertEquals(1, occurrences(output, "Уведомление:"));
        assertTrue(output.contains("00000001"));
        assertTrue(service.list().isEmpty());
        assertTrue(browser.opened.isEmpty());
    }

    @Test
    void reportsBrowserFailuresAndPreservesTheVisitCounter() {
        service.create("https://example.org/one", 1L);
        browser.fail = true;

        String output = run("open 00000001\ninfo 00000001\nexit\n");

        assertTrue(output.contains("Ошибка:"));
        assertFalse(output.contains("Открыто в браузере:"));
        assertEquals(0, service.info("00000001").getVisits());
        assertTrue(output.contains("Переходы: 0/1"));
    }

    @Test
    void reportsInputFailureAsADomainError() {
        Reader brokenInput = new Reader() {
            @Override
            public int read(char[] buffer, int offset, int length) throws IOException {
                throw new IOException("input unavailable");
            }

            @Override
            public void close() {
            }
        };
        ConsoleApp app = new ConsoleApp(service, brokenInput, new PrintWriter(new StringWriter()));

        ShortenerException exception = assertThrows(ShortenerException.class, app::run);

        assertEquals("Не удалось прочитать команду.", exception.getMessage());
    }

    private String run(String commands) {
        StringWriter captured = new StringWriter();
        new ConsoleApp(service, new StringReader(commands), new PrintWriter(captured)).run();
        return captured.toString();
    }

    private static int occurrences(String text, String part) {
        return text.split(part, -1).length - 1;
    }

    private static final class MemoryRepository implements LinkRepository {
        private LinkState state = new LinkState();

        @Override
        public LinkState load() {
            return state.copy();
        }

        @Override
        public void save(LinkState updated) {
            state = updated.copy();
        }

        @Override
        public void close() {
        }
    }

    private static final class RecordingBrowser implements BrowserOpener {
        private final List<URI> opened = new ArrayList<>();
        private boolean fail;

        @Override
        public void open(URI uri) {
            if (fail) {
                throw new ShortenerException("Тестовый браузер недоступен.");
            }
            opened.add(uri);
        }
    }

    private static final class AdjustableClock extends Clock {
        private Instant now;

        private AdjustableClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
