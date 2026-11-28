package ru.mephi.shortener.core;

import java.net.URI;
import java.time.Duration;

public final class LinkSettings {
    private final Duration ttl;
    private final long defaultLimit;
    private final long maxLimit;
    private final int codeLength;
    private final int generationAttempts;
    private final String baseUrl;

    public LinkSettings(Duration ttl, long defaultLimit, long maxLimit,
            int codeLength, int generationAttempts, String baseUrl) {
        if (ttl == null || ttl.isZero() || ttl.isNegative() || ttl.compareTo(Duration.ofDays(3650)) > 0) {
            throw new ShortenerException("TTL должен быть положительным и не превышать 3650 дней.");
        }
        if (defaultLimit <= 0 || maxLimit < defaultLimit || maxLimit > 1_000_000_000L) {
            throw new ShortenerException("Лимиты должны удовлетворять условию 1 <= default <= max <= 1000000000.");
        }
        if (codeLength < 4 || codeLength > 32 || generationAttempts < 1 || generationAttempts > 10000) {
            throw new ShortenerException("Длина кода: 4–32; число попыток генерации: 1–10000.");
        }
        URI base = UrlValidator.parse(baseUrl);
        if (!base.toString().endsWith("/") || base.getRawQuery() != null || base.getRawFragment() != null) {
            throw new ShortenerException("Префикс коротких ссылок должен оканчиваться / и не содержать query или fragment.");
        }
        this.ttl = ttl;
        this.defaultLimit = defaultLimit;
        this.maxLimit = maxLimit;
        this.codeLength = codeLength;
        this.generationAttempts = generationAttempts;
        this.baseUrl = base.toASCIIString();
    }

    public Duration getTtl() {
        return ttl;
    }

    public long getDefaultLimit() {
        return defaultLimit;
    }

    public long getMaxLimit() {
        return maxLimit;
    }

    public int getCodeLength() {
        return codeLength;
    }

    public int getGenerationAttempts() {
        return generationAttempts;
    }

    public String getBaseUrl() {
        return baseUrl;
    }
}
