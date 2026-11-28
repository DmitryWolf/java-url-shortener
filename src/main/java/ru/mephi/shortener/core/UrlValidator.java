package ru.mephi.shortener.core;

import java.net.URI;
import java.net.URISyntaxException;

public final class UrlValidator {
    private UrlValidator() {
    }

    public static URI parse(String value) {
        if (value == null || value.isBlank() || value.length() > 8192) {
            throw new ShortenerException("URL должен содержать от 1 до 8192 символов.");
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || uri.getHost() == null || uri.getHost().isBlank() || uri.getRawUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw new ShortenerException("Введите полный HTTP/HTTPS URL с корректным хостом, без логина и пароля.");
            }
            return uri;
        } catch (URISyntaxException exception) {
            throw new ShortenerException("Некорректный URL: проверьте адрес и кодирование пробелов.", exception);
        }
    }
}
