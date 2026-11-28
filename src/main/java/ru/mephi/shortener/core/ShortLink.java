package ru.mephi.shortener.core;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

public final class ShortLink {
    private final String code;
    private final UUID ownerId;
    private final URI url;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final long limit;
    private final long visits;

    public ShortLink(String code, UUID ownerId, URI url, Instant createdAt,
            Instant expiresAt, long limit, long visits) {
        this.code = code;
        this.ownerId = ownerId;
        this.url = url;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.limit = limit;
        this.visits = visits;
    }

    public String getCode() {
        return code;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public URI getUrl() {
        return url;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public long getLimit() {
        return limit;
    }

    public long getVisits() {
        return visits;
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public ShortLink withLimit(long value) {
        return new ShortLink(code, ownerId, url, createdAt, expiresAt, value, visits);
    }

    public ShortLink withUrl(URI value) {
        return new ShortLink(code, ownerId, value, createdAt, expiresAt, limit, visits);
    }

    public ShortLink withVisits(long value) {
        return new ShortLink(code, ownerId, url, createdAt, expiresAt, limit, value);
    }
}
