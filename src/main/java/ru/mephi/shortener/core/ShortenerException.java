package ru.mephi.shortener.core;

public class ShortenerException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ShortenerException(String message) {
        super(message);
    }

    public ShortenerException(String message, Throwable cause) {
        super(message, cause);
    }
}
