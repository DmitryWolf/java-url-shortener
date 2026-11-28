package ru.mephi.shortener.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkServiceTest {
    private MemoryRepository repository;
    private MutableClock clock;
    private RecordingBrowser browser;
    private LinkSettings settings;
    private LinkService service;

    @BeforeEach
    void setUp() {
        repository = new MemoryRepository();
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        browser = new RecordingBrowser();
        settings = new LinkSettings(Duration.ofDays(1), 10, 100, 8, 3, "https://short.example/");
        service = new LinkService(repository, new SequentialGenerator(), browser, clock, settings);
    }

    @Test
    void createsAndPersistsAnIdentityOnlyWithTheFirstSuccessfulLink() {
        assertTrue(service.currentUser().isEmpty());
        assertThrows(ShortenerException.class, () -> service.create("not-a-url", null));
        assertTrue(service.currentUser().isEmpty());

        ShortLink first = service.create("https://example.com/article", null);
        ShortLink second = service.create("https://example.com/article", 2L);

        assertEquals(first.getOwnerId(), second.getOwnerId());
        assertEquals(first.getOwnerId(), repository.saved.getCurrentUser());
        assertNotEquals(first.getCode(), second.getCode());
        assertEquals(10, first.getLimit());
        assertEquals(2, service.list().size());
    }

    @Test
    void givesDifferentUsersIndependentLinksToTheSameResource() {
        ShortLink first = service.create("https://example.com", 1L);
        service.newUser();
        assertTrue(service.currentUser().isEmpty());
        ShortLink second = service.create("https://example.com", 2L);

        assertNotEquals(first.getOwnerId(), second.getOwnerId());
        assertNotEquals(first.getCode(), second.getCode());
        assertEquals(1, service.list().size());
        service.open(first.getCode());
        assertEquals(0, service.info(second.getCode()).getVisits());
        service.useUser(first.getOwnerId().toString());
        assertEquals(1, service.info(first.getCode()).getVisits());
    }

    @Test
    void retriesCollisionsWithoutSharingACode() {
        Queue<String> codes = new ArrayDeque<>(Arrays.asList("Same0001", "Same0001", "Next0002"));
        service = new LinkService(repository, length -> codes.remove(), browser, clock, settings);

        ShortLink first = service.create("https://example.com/one", null);
        ShortLink second = service.create("https://example.com/two", null);

        assertEquals("Same0001", first.getCode());
        assertEquals("Next0002", second.getCode());
    }

    @Test
    void neverReusesDeletedOrExpiredCodes() {
        Queue<String> codes = new ArrayDeque<>(Arrays.asList("Code0001", "Code0001", "Code0002",
                "Code0001", "Code0002", "Code0003"));
        service = new LinkService(repository, length -> codes.remove(), browser, clock, settings);
        ShortLink first = service.create("https://example.com/one", null);
        service.delete(first.getCode());
        ShortLink second = service.create("https://example.com/two", null);
        clock.advance(Duration.ofDays(1));
        service.cleanupExpired();

        ShortLink third = service.create("https://example.com/three", null);

        assertEquals("Code0003", third.getCode());
        assertEquals(2, repository.saved.getRetired().size());
        assertThrows(ShortenerException.class, () -> service.open(second.getCode()));
    }

    @Test
    void stopsAfterTheConfiguredNumberOfCollisionAttempts() {
        AtomicInteger calls = new AtomicInteger();
        service = new LinkService(repository, length -> {
            calls.incrementAndGet();
            return "Same0001";
        }, browser, clock, settings);
        service.create("https://example.com/one", null);

        assertThrows(ShortenerException.class, () -> service.create("https://example.com/two", null));

        assertEquals(4, calls.get());
        assertEquals(1, service.list().size());
    }

    @Test
    void allowsTheLastVisitAndBlocksTheNextOne() {
        ShortLink link = service.create("https://example.com/path?a=1&b=2", 2L);

        assertEquals(1, service.open(service.shortUrl(link)).getVisits());
        assertEquals(2, service.open(link.getCode()).getVisits());
        ShortenerException error = assertThrows(ShortenerException.class, () -> service.open(link.getCode()));

        assertTrue(error.getMessage().contains("Лимит"));
        assertEquals(2, browser.opened.size());
        assertEquals(link.getUrl(), browser.opened.get(0));
        assertEquals(2, repository.saved.getLinks().get(link.getCode()).getVisits());
        assertEquals(1, service.drainNotifications().size());
        assertTrue(service.drainNotifications().isEmpty());
    }

    @Test
    void restoresQuotaAndNotificationsIfTheBrowserFails() {
        ShortLink link = service.create("https://example.com", 1L);
        browser.fail = true;

        assertThrows(ShortenerException.class, () -> service.open(link.getCode()));

        assertEquals(0, service.info(link.getCode()).getVisits());
        assertEquals(0, repository.saved.getLinks().get(link.getCode()).getVisits());
        assertTrue(service.drainNotifications().isEmpty());
        browser.fail = false;
        assertEquals(1, service.open(link.getCode()).getVisits());
    }

    @Test
    void doesNotOpenTheBrowserIfReservingAVisitCannotBeSaved() {
        ShortLink link = service.create("https://example.com", 1L);
        repository.failAt = repository.saves + 1;

        assertThrows(ShortenerException.class, () -> service.open(link.getCode()));

        assertEquals(0, browser.opened.size());
        assertEquals(0, service.info(link.getCode()).getVisits());
    }

    @Test
    void keepsTheReservationIfBothTheBrowserAndRollbackFail() {
        ShortLink link = service.create("https://example.com", 1L);
        browser.fail = true;
        repository.failAt = repository.saves + 2;

        ShortenerException error = assertThrows(ShortenerException.class, () -> service.open(link.getCode()));

        assertTrue(error.getMessage().contains("резерв"));
        assertEquals(1, service.info(link.getCode()).getVisits());
        assertThrows(ShortenerException.class, () -> service.open(link.getCode()));
    }

    @Test
    void increasingALimitUnblocksWithoutResettingVisitsOrExpiration() {
        ShortLink link = service.create("https://example.com", 1L);
        service.open(link.getCode());
        clock.advance(Duration.ofHours(3));

        ShortLink changed = service.setLimit(link.getCode(), 2);

        assertEquals(1, changed.getVisits());
        assertEquals(link.getExpiresAt(), changed.getExpiresAt());
        assertEquals(2, service.open(link.getCode()).getVisits());
    }

    @Test
    void refusesALimitBelowTheUsedCountAndAllowsAnEqualLimit() {
        ShortLink link = service.create("https://example.com", 5L);
        service.open(link.getCode());
        service.open(link.getCode());

        assertThrows(ShortenerException.class, () -> service.setLimit(link.getCode(), 1));
        service.setLimit(link.getCode(), 2);

        assertThrows(ShortenerException.class, () -> service.open(link.getCode()));
        assertEquals(1, service.drainNotifications().size());
    }

    @Test
    void changingTheUrlPreservesOwnershipCountersAndLifetime() {
        ShortLink link = service.create("https://example.com/old", 5L);
        service.open(link.getCode());
        clock.advance(Duration.ofHours(1));

        ShortLink updated = service.setUrl(link.getCode(), "https://example.com/new?q=hello%20world");

        assertEquals(1, updated.getVisits());
        assertEquals(link.getOwnerId(), updated.getOwnerId());
        assertEquals(link.getCreatedAt(), updated.getCreatedAt());
        assertEquals(link.getExpiresAt(), updated.getExpiresAt());
        service.open(link.getCode());
        assertEquals(updated.getUrl(), browser.opened.get(1));
    }

    @Test
    void forbidsAnotherUserFromViewingChangingOrDeletingALink() {
        ShortLink first = service.create("https://example.com/private", 2L);
        service.newUser();
        service.create("https://example.org", null);

        assertThrows(ShortenerException.class, () -> service.info(first.getCode()));
        assertThrows(ShortenerException.class, () -> service.setLimit(first.getCode(), 3));
        assertThrows(ShortenerException.class, () -> service.setUrl(first.getCode(), "https://example.net"));
        assertThrows(ShortenerException.class, () -> service.delete(first.getCode()));
        assertEquals(first.getUrl(), repository.saved.getLinks().get(first.getCode()).getUrl());
        assertEquals(2, repository.saved.getLinks().get(first.getCode()).getLimit());
    }

    @Test
    void permitsPublicVisitsWithoutCreatingAnIdentity() {
        ShortLink link = service.create("https://example.com", 2L);
        service.newUser();

        service.open(link.getCode());

        assertTrue(service.currentUser().isEmpty());
        assertThrows(ShortenerException.class, () -> service.delete(link.getCode()));
    }

    @Test
    void expiresExactlyAtTheDeadlineAndPersistsDeletionAndReason() {
        ShortLink link = service.create("https://example.com", 3L);
        clock.advance(Duration.ofDays(1).minusNanos(1));
        service.open(link.getCode());
        clock.advance(Duration.ofNanos(1));

        ShortenerException error = assertThrows(ShortenerException.class, () -> service.open(link.getCode()));

        assertTrue(error.getMessage().contains("истёк"));
        assertFalse(repository.saved.getLinks().containsKey(link.getCode()));
        assertEquals(RetiredLink.Reason.EXPIRED, repository.saved.getRetired().get(link.getCode()).getReason());
        assertEquals(1, browser.opened.size());
        assertTrue(service.drainNotifications().get(0).contains("истёк"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT1H", "PT24H"})
    void usesTheSystemTtlAndCleansUpWithoutAnyVisit(String duration) {
        Duration ttl = Duration.parse(duration);
        LinkSettings configured = new LinkSettings(ttl, 10, 100, 8, 3, "https://short.example/");
        service = new LinkService(repository, new SequentialGenerator(), browser, clock, configured);
        ShortLink link = service.create("https://example.com", null);

        assertEquals(clock.instant().plus(ttl), link.getExpiresAt());
        clock.advance(ttl);
        assertEquals(1, service.cleanupExpired());
        assertEquals(0, service.cleanupExpired());
        assertTrue(service.list().isEmpty());
    }

    @Test
    void restoresTheSessionAndCleansExpiredLinksOnStartup() {
        ShortLink link = service.create("https://example.com", null);
        clock.advance(Duration.ofDays(2));

        LinkService restarted = new LinkService(repository, new SequentialGenerator(), browser, clock, settings);

        assertEquals(link.getOwnerId(), restarted.currentUser().orElseThrow());
        assertTrue(restarted.list().isEmpty());
        assertTrue(restarted.drainNotifications().get(0).contains("истёк"));
    }

    @Test
    void deliversNotificationsOnlyToTheirOwner() {
        ShortLink first = service.create("https://example.com", 1L);
        service.newUser();
        service.create("https://example.org", 2L);
        service.open(first.getCode());

        assertTrue(service.drainNotifications().isEmpty());
        service.useUser(first.getOwnerId().toString());
        assertTrue(service.drainNotifications().get(0).contains(first.getCode()));
        assertTrue(service.drainNotifications().isEmpty());
    }

    @Test
    void allowsOnlyKnownCanonicalUuids() {
        assertThrows(ShortenerException.class, () -> service.useUser("1-1-1-1-1"));
        assertThrows(ShortenerException.class, () -> service.useUser(UUID.randomUUID().toString()));
        assertThrows(ShortenerException.class, () -> service.useUser(null));
        assertTrue(service.currentUser().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "file:///tmp/test", "javascript:alert(1)", "ftp://example.com",
            "https:///path", "https://example.com/a b", "https://user:pass@example.com", "https://host:70000"})
    void rejectsInvalidUrlsWithoutCreatingAnIdentity(String url) {
        assertThrows(ShortenerException.class, () -> service.create(url, null));
        assertTrue(service.currentUser().isEmpty());
        assertTrue(repository.saved.getLinks().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 101, Long.MAX_VALUE})
    void rejectsLimitsOutsideConfiguration(long limit) {
        assertThrows(ShortenerException.class, () -> service.create("https://example.com", limit));
        assertTrue(service.currentUser().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example/Code0001", "https://short.example/Code0001?x=1",
            "../Code0001", "", "Code0001/extra"})
    void rejectsForeignOrMalformedShortReferences(String value) {
        assertThrows(ShortenerException.class, () -> service.open(value));
        assertTrue(browser.opened.isEmpty());
    }

    @Test
    void preventsConcurrentVisitsFromExceedingTheLimit() throws Exception {
        ShortLink link = service.create("https://example.com", 5L);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int attempt = 0; attempt < 30; attempt++) {
                futures.add(pool.submit(() -> {
                    try {
                        service.open(link.getCode());
                        return true;
                    } catch (ShortenerException exception) {
                        return false;
                    }
                }));
            }
            int succeeded = 0;
            for (Future<Boolean> future : futures) {
                if (future.get()) {
                    succeeded++;
                }
            }
            assertEquals(5, succeeded);
            assertEquals(5, browser.opened.size());
            assertEquals(5, service.info(link.getCode()).getVisits());
        } finally {
            pool.shutdownNow();
        }
    }

    private static final class MemoryRepository implements LinkRepository {
        private LinkState saved = new LinkState();
        private int saves;
        private int failAt = -1;

        @Override
        public LinkState load() {
            return saved.copy();
        }

        @Override
        public void save(LinkState state) {
            saves++;
            if (saves == failAt) {
                throw new ShortenerException("Ошибка сохранения.");
            }
            saved = state.copy();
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
                throw new ShortenerException("Браузер недоступен.");
            }
            opened.add(uri);
        }
    }

    private static final class SequentialGenerator implements CodeGenerator {
        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public String nextCode(int length) {
            return String.format(Locale.ROOT, "C%0" + (length - 1) + "d", counter.incrementAndGet());
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
