package ru.mephi.shortener.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import ru.mephi.shortener.core.ShortenerException;

class ExpirationSchedulerTest {
    @Test
    void notifiesAboutExpirationAndSuggestsCreatingANewLink() {
        List<String> messages = new ArrayList<>();
        try (ExpirationScheduler scheduler = new ExpirationScheduler(() -> 2, Duration.ofDays(1), messages::add)) {
            scheduler.runCleanup();
            assertEquals(1, messages.size());
            assertTrue(messages.get(0).contains("2"));
            assertTrue(messages.get(0).contains("Создайте новую ссылку"));
        }
    }

    @Test
    void doesNotPrintAnExpirationMessageWhenNothingExpired() {
        List<String> messages = new ArrayList<>();
        try (ExpirationScheduler scheduler = new ExpirationScheduler(() -> 0, Duration.ofDays(1), messages::add)) {
            scheduler.runCleanup();
            assertTrue(messages.isEmpty());
        }
    }

    @Test
    void automaticallyRunsCleanupOnADaemonThread() throws InterruptedException {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Thread> thread = new AtomicReference<>();
        ExpirationScheduler scheduler = new ExpirationScheduler(() -> {
            thread.set(Thread.currentThread());
            finished.countDown();
            return 0;
        }, Duration.ofMillis(10), message -> { });
        try (scheduler) {
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertTrue(thread.get().isDaemon());
            assertFalse(thread.get().equals(Thread.currentThread()));
        }
    }

    @Test
    void continuesSchedulingAfterACleanupFailure() throws InterruptedException {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch recovered = new CountDownLatch(1);
        ExpirationScheduler scheduler = new ExpirationScheduler(() -> {
            if (attempts.incrementAndGet() == 1) {
                throw new ShortenerException("Simulated storage failure");
            }
            recovered.countDown();
            return 0;
        }, Duration.ofMillis(10), message -> { });
        try (scheduler) {
            assertTrue(recovered.await(5, TimeUnit.SECONDS));
            assertTrue(attempts.get() >= 2);
        }
    }

    @Test
    void loggerFailureDoesNotStopLaterCleanup() {
        AtomicInteger attempts = new AtomicInteger();
        try (ExpirationScheduler scheduler = new ExpirationScheduler(() -> {
            attempts.incrementAndGet();
            return 1;
        }, Duration.ofDays(1), message -> {
            throw new IllegalStateException("Simulated output failure");
        })) {
            scheduler.runCleanup();
            scheduler.runCleanup();
            assertEquals(2, attempts.get());
        }
    }

    @Test
    void rejectsZeroOrExcessiveCleanupIntervals() {
        assertThrows(ShortenerException.class,
                () -> new ExpirationScheduler(() -> 0, Duration.ZERO, message -> { }));
        assertThrows(ShortenerException.class,
                () -> new ExpirationScheduler(() -> 0, Duration.ofDays(2), message -> { }));
    }
}
