package ru.mephi.shortener.core;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class LinkService {
    private final LinkRepository repository;
    private final CodeGenerator generator;
    private final BrowserOpener browser;
    private final Clock clock;
    private final LinkSettings settings;
    private LinkState state;

    public LinkService(LinkRepository repository, CodeGenerator generator,
            BrowserOpener browser, Clock clock, LinkSettings settings) {
        this.repository = Objects.requireNonNull(repository);
        this.generator = Objects.requireNonNull(generator);
        this.browser = Objects.requireNonNull(browser);
        this.clock = Objects.requireNonNull(clock);
        this.settings = Objects.requireNonNull(settings);
        state = repository.load().copy();
        cleanupExpired();
    }

    public synchronized Optional<UUID> currentUser() {
        return Optional.ofNullable(state.getCurrentUser());
    }

    public synchronized void newUser() {
        if (state.getCurrentUser() != null) {
            LinkState next = state.copy();
            next.setCurrentUser(null);
            commit(next);
        }
    }

    public synchronized void useUser(String value) {
        UUID id;
        try {
            id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ShortenerException("Некорректный UUID. Используйте идентификатор, выданный при создании ссылки.");
        }
        if (!state.getUsers().contains(id)) {
            throw new ShortenerException("Такой пользователь не найден. Для нового пользователя введите new-user.");
        }
        if (!id.equals(state.getCurrentUser())) {
            LinkState next = state.copy();
            next.setCurrentUser(id);
            commit(next);
        }
    }

    public synchronized ShortLink create(String value, Long requestedLimit) {
        URI url = UrlValidator.parse(value);
        long limit = requestedLimit == null ? settings.getDefaultLimit() : requestedLimit;
        validateLimit(limit);
        cleanupExpired();
        String code = generateUniqueCode();
        Instant created = clock.instant();
        UUID owner = state.getCurrentUser() == null ? UUID.randomUUID() : state.getCurrentUser();
        ShortLink link = new ShortLink(code, owner, url, created, created.plus(settings.getTtl()), limit, 0);
        LinkState next = state.copy();
        next.getUsers().add(owner);
        next.setCurrentUser(owner);
        next.getLinks().put(code, link);
        commit(next);
        return link;
    }

    public synchronized ShortLink open(String reference) {
        cleanupExpired();
        ShortLink link = findActive(reference);
        if (link.getVisits() >= link.getLimit()) {
            throw new ShortenerException(exhaustedMessage(link.getCode()));
        }
        LinkState before = state;
        ShortLink visited = link.withVisits(link.getVisits() + 1);
        LinkState next = state.copy();
        next.getLinks().put(link.getCode(), visited);
        if (visited.getVisits() == visited.getLimit()) {
            next.notifyUser(link.getOwnerId(), exhaustedMessage(link.getCode()));
        }
        commit(next);

        try {
            browser.open(link.getUrl());
        } catch (RuntimeException exception) {
            try {
                commit(before);
            } catch (RuntimeException rollbackFailure) {
                ShortenerException failure = new ShortenerException(
                        "Браузер не открылся, а отменить резерв перехода не удалось. Проверьте хранилище.",
                        rollbackFailure);
                failure.addSuppressed(exception);
                throw failure;
            }
            throw new ShortenerException("Не удалось открыть браузер. Переход не засчитан. "
                    + exception.getMessage(), exception);
        }
        return visited;
    }

    public synchronized List<ShortLink> list() {
        cleanupExpired();
        UUID owner = requireUser();
        List<ShortLink> result = new ArrayList<>();
        for (ShortLink link : state.getLinks().values()) {
            if (owner.equals(link.getOwnerId())) {
                result.add(link);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public synchronized ShortLink info(String reference) {
        cleanupExpired();
        return requireOwned(reference);
    }

    public synchronized ShortLink setLimit(String reference, long limit) {
        cleanupExpired();
        ShortLink link = requireOwned(reference);
        validateLimit(limit);
        if (limit < link.getVisits()) {
            throw new ShortenerException("Новый лимит не может быть меньше уже использованных переходов: "
                    + link.getVisits() + ".");
        }
        ShortLink updated = link.withLimit(limit);
        LinkState next = state.copy();
        next.getLinks().put(link.getCode(), updated);
        if (limit == link.getVisits() && link.getLimit() > link.getVisits()) {
            next.notifyUser(link.getOwnerId(), exhaustedMessage(link.getCode()));
        }
        commit(next);
        return updated;
    }

    public synchronized ShortLink setUrl(String reference, String value) {
        cleanupExpired();
        ShortLink link = requireOwned(reference);
        ShortLink updated = link.withUrl(UrlValidator.parse(value));
        LinkState next = state.copy();
        next.getLinks().put(link.getCode(), updated);
        commit(next);
        return updated;
    }

    public synchronized void delete(String reference) {
        cleanupExpired();
        ShortLink link = requireOwned(reference);
        LinkState next = state.copy();
        next.getLinks().remove(link.getCode());
        next.getRetired().put(link.getCode(),
                new RetiredLink(link.getOwnerId(), RetiredLink.Reason.DELETED, clock.instant()));
        commit(next);
    }

    public synchronized int cleanupExpired() {
        Instant now = clock.instant();
        LinkState next = state.copy();
        int removed = 0;
        for (ShortLink link : state.getLinks().values()) {
            if (link.isExpired(now)) {
                next.getLinks().remove(link.getCode());
                next.getRetired().put(link.getCode(),
                        new RetiredLink(link.getOwnerId(), RetiredLink.Reason.EXPIRED, now));
                next.notifyUser(link.getOwnerId(), expiredMessage(link.getCode()));
                removed++;
            }
        }
        if (removed > 0) {
            commit(next);
        }
        return removed;
    }

    public synchronized List<String> drainNotifications() {
        UUID owner = state.getCurrentUser();
        if (owner == null || !state.getNotifications().containsKey(owner)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>(state.getNotifications().get(owner));
        LinkState next = state.copy();
        next.getNotifications().remove(owner);
        commit(next);
        return Collections.unmodifiableList(result);
    }

    public String shortUrl(ShortLink link) {
        return settings.getBaseUrl() + link.getCode();
    }

    private UUID requireUser() {
        if (state.getCurrentUser() == null) {
            throw new ShortenerException("Сначала создайте ссылку командой create или выберите пользователя командой use.");
        }
        return state.getCurrentUser();
    }

    private ShortLink requireOwned(String reference) {
        UUID owner = requireUser();
        ShortLink link = findActive(reference);
        if (!owner.equals(link.getOwnerId())) {
            throw new ShortenerException("Нет доступа: изменять, удалять и просматривать параметры может только владелец.");
        }
        return link;
    }

    private ShortLink findActive(String reference) {
        String code = resolveCode(reference);
        ShortLink link = state.getLinks().get(code);
        if (link != null) {
            return link;
        }
        RetiredLink retired = state.getRetired().get(code);
        if (retired != null && retired.getReason() == RetiredLink.Reason.EXPIRED) {
            throw new ShortenerException(expiredMessage(code));
        }
        if (retired != null) {
            throw new ShortenerException("Ссылка удалена владельцем. Создайте новую ссылку.");
        }
        throw new ShortenerException("Короткая ссылка не найдена. Проверьте адрес или создайте новую ссылку.");
    }

    private String resolveCode(String reference) {
        if (reference == null) {
            throw new ShortenerException("Укажите короткую ссылку или её код.");
        }
        String code = reference.startsWith(settings.getBaseUrl())
                ? reference.substring(settings.getBaseUrl().length()) : reference;
        if (!code.matches("[A-Za-z0-9]{4,32}")) {
            throw new ShortenerException("Укажите код или короткий адрес, выданный этим сервисом.");
        }
        return code;
    }

    private String generateUniqueCode() {
        for (int attempt = 0; attempt < settings.getGenerationAttempts(); attempt++) {
            String candidate = generator.nextCode(settings.getCodeLength());
            if (candidate == null || !candidate.matches("[A-Za-z0-9]{" + settings.getCodeLength() + "}")) {
                throw new ShortenerException("Генератор вернул некорректный код.");
            }
            if (!state.getLinks().containsKey(candidate) && !state.getRetired().containsKey(candidate)) {
                return candidate;
            }
        }
        throw new ShortenerException("Не удалось подобрать уникальный код. Повторите создание ссылки.");
    }

    private void validateLimit(long limit) {
        if (limit < 1 || limit > settings.getMaxLimit()) {
            throw new ShortenerException("Лимит должен быть целым числом от 1 до " + settings.getMaxLimit() + ".");
        }
    }

    private String exhaustedMessage(String code) {
        return "Лимит переходов по ссылке " + settings.getBaseUrl() + code
                + " исчерпан. Создайте новую ссылку или увеличьте лимит своей ссылки.";
    }

    private String expiredMessage(String code) {
        return "Срок действия ссылки " + settings.getBaseUrl() + code + " истёк. Создайте новую ссылку.";
    }

    private void commit(LinkState next) {
        repository.save(next.copy());
        state = next;
    }
}
