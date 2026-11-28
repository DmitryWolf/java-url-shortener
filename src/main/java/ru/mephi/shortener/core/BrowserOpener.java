package ru.mephi.shortener.core;

import java.net.URI;

@FunctionalInterface
public interface BrowserOpener {
    void open(URI uri) throws ShortenerException;
}
