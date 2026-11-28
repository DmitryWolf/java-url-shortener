package ru.mephi.shortener.infra;

import java.security.SecureRandom;
import ru.mephi.shortener.core.CodeGenerator;
import ru.mephi.shortener.core.ShortenerException;

public final class RandomCodeGenerator implements CodeGenerator {
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private final SecureRandom random = new SecureRandom();

    @Override
    public String nextCode(int length) {
        if (length < 4 || length > 32) {
            throw new ShortenerException("Длина короткого кода должна быть от 4 до 32.");
        }
        StringBuilder code = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
}
