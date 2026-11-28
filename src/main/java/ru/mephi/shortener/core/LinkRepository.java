package ru.mephi.shortener.core;

public interface LinkRepository extends AutoCloseable {
    LinkState load();

    void save(LinkState state);

    @Override
    void close();
}
