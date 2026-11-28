package ru.mephi.shortener.core;

@FunctionalInterface
public interface CodeGenerator {
    String nextCode(int length);
}
