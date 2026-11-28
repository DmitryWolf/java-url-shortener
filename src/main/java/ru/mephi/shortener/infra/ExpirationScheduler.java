package ru.mephi.shortener.infra;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import ru.mephi.shortener.core.LinkService;
import ru.mephi.shortener.core.ShortenerException;

public final class ExpirationScheduler implements AutoCloseable {
    private final ScheduledExecutorService executor;
    private final IntSupplier cleanup;
    private final Consumer<String> logger;

    public ExpirationScheduler(LinkService service, Duration interval, Consumer<String> logger) {
        this(service::cleanupExpired, interval, logger);
    }

    ExpirationScheduler(IntSupplier cleanup, Duration interval, Consumer<String> logger) {
        this.cleanup = Objects.requireNonNull(cleanup);
        this.logger = Objects.requireNonNull(logger);
        if (interval == null || interval.compareTo(Duration.ofMillis(1)) < 0
                || interval.compareTo(Duration.ofDays(1)) > 0) {
            throw new ShortenerException("Интервал очистки должен быть от 1 мс до 24 часов.");
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "shortener-expiration");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::runCleanup, interval.toMillis(),
                interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    void runCleanup() {
        try {
            int removed = cleanup.getAsInt();
            if (removed > 0) {
                log("Истёк срок действия ссылок: " + removed + ". Ссылки удалены. Создайте новую ссылку при необходимости.");
            }
        } catch (RuntimeException exception) {
            log("Ошибка фоновой очистки. Данные сохранены; следующая попытка будет выполнена автоматически.");
        }
    }

    private void log(String message) {
        try {
            logger.accept(message);
        } catch (RuntimeException exception) {
            return;
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                log("Фоновая очистка не завершилась за 5 секунд.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
