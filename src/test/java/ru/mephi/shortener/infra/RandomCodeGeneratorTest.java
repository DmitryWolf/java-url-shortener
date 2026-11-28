package ru.mephi.shortener.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.mephi.shortener.core.ShortenerException;

class RandomCodeGeneratorTest {
    @ParameterizedTest
    @ValueSource(ints = {4, 8, 32})
    void producesTheRequestedNumberOfBase62Characters(int length) {
        String code = new RandomCodeGenerator().nextCode(length);

        assertEquals(length, code.length());
        assertTrue(code.matches("[A-Za-z0-9]+"));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 3, 33})
    void rejectsUnsupportedLengths(int length) {
        assertThrows(ShortenerException.class, () -> new RandomCodeGenerator().nextCode(length));
    }
}
