package ru.mephi.shortener.core;

import java.time.Instant;
import java.util.UUID;

public final class RetiredLink {
    public enum Reason {
        EXPIRED, DELETED
    }

    private final UUID ownerId;
    private final Reason reason;
    private final Instant retiredAt;

    public RetiredLink(UUID ownerId, Reason reason, Instant retiredAt) {
        this.ownerId = ownerId;
        this.reason = reason;
        this.retiredAt = retiredAt;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public Reason getReason() {
        return reason;
    }

    public Instant getRetiredAt() {
        return retiredAt;
    }
}
