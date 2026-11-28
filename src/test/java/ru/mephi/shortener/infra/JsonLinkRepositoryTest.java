package ru.mephi.shortener.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.mephi.shortener.core.LinkState;
import ru.mephi.shortener.core.RetiredLink;
import ru.mephi.shortener.core.ShortLink;
import ru.mephi.shortener.core.ShortenerException;

class JsonLinkRepositoryTest {
    private static final UUID OWNER = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID SECOND_OWNER = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final Instant CREATED = Instant.parse("2026-11-19T12:00:00Z");
    private static final Instant EXPIRES = CREATED.plusSeconds(3600);

    @TempDir
    Path directory;

    @Test
    void missingFileCreatesAnEmptyStateWithoutCreatingData() {
        Path file = directory.resolve("nested/links.json");
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            LinkState state = repository.load();
            assertTrue(state.getUsers().isEmpty());
            assertTrue(state.getLinks().isEmpty());
            assertNull(state.getCurrentUser());
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void emptyStateCanBeSavedAndLoaded() {
        try (JsonLinkRepository repository = new JsonLinkRepository(directory.resolve("x"))) {
            repository.save(new LinkState());
            assertNull(repository.load().getCurrentUser());
            assertTrue(repository.load().getUsers().isEmpty());
        }
    }

    @Test
    void restartRestoresUsersLinksCountersRetiredCodesAndNotifications() {
        Path file = directory.resolve("links.json");
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            repository.save(sampleState());
        }
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            LinkState restored = repository.load();
            ShortLink link = restored.getLinks().get("Abcd1234");
            assertEquals(2, restored.getUsers().size());
            assertEquals(OWNER, restored.getCurrentUser());
            assertEquals(OWNER, link.getOwnerId());
            assertEquals(URI.create("https://example.com/page?q=1&lang=ru"), link.getUrl());
            assertEquals(CREATED, link.getCreatedAt());
            assertEquals(EXPIRES, link.getExpiresAt());
            assertEquals(10, link.getLimit());
            assertEquals(4, link.getVisits());
            assertEquals(SECOND_OWNER, restored.getRetired().get("Oldx1234").getOwnerId());
            assertEquals(RetiredLink.Reason.EXPIRED, restored.getRetired().get("Oldx1234").getReason());
            assertEquals(CREATED, restored.getRetired().get("Oldx1234").getRetiredAt());
            assertEquals(List.of("Срок действия истёк. Создайте новую ссылку."),
                    restored.getNotifications().get(SECOND_OWNER));
        }
    }

    @Test
    void loadedStateDoesNotShareMutableCollectionsWithLaterLoads() {
        try (JsonLinkRepository repository = new JsonLinkRepository(directory.resolve("links.json"))) {
            repository.save(sampleState());
            LinkState first = repository.load();
            first.getUsers().clear();
            first.getNotifications().get(SECOND_OWNER).clear();
            assertEquals(2, repository.load().getUsers().size());
            assertEquals(1, repository.load().getNotifications().get(SECOND_OWNER).size());
        }
    }

    @Test
    void rejectsASecondRepositoryUntilTheFirstOneCloses() {
        Path file = directory.resolve("links.json");
        try (JsonLinkRepository first = new JsonLinkRepository(file)) {
            assertThrows(ShortenerException.class, () -> new JsonLinkRepository(file));
            first.save(sampleState());
        }
        try (JsonLinkRepository next = new JsonLinkRepository(file)) {
            assertEquals(1, next.load().getLinks().size());
        }
    }

    @Test
    void refusesOperationsAfterClose() {
        JsonLinkRepository repository = new JsonLinkRepository(directory.resolve("links.json"));
        repository.close();
        repository.close();
        assertThrows(ShortenerException.class, repository::load);
        assertThrows(ShortenerException.class, () -> repository.save(sampleState()));
    }

    @Test
    void rejectedSavePreservesThePreviousFileExactly() throws IOException {
        Path file = directory.resolve("links.json");
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            repository.save(sampleState());
            String original = Files.readString(file);
            LinkState invalid = sampleState();
            invalid.getUsers().remove(OWNER);
            assertThrows(ShortenerException.class, () -> repository.save(invalid));
            assertEquals(original, Files.readString(file));
            assertEquals(4, repository.load().getLinks().get("Abcd1234").getVisits());
        }
    }

    @Test
    void replacingTheFileDoesNotLeaveTemporaryFiles() throws IOException {
        Path file = directory.resolve("links.json");
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            LinkState state = sampleState();
            repository.save(state);
            state.getLinks().put("Abcd1234", state.getLinks().get("Abcd1234").withVisits(5));
            repository.save(state);
            assertEquals(5, repository.load().getLinks().get("Abcd1234").getVisits());
            try (Stream<Path> files = Files.list(directory)) {
                assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".tmp")));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "{", "null", "[]", "{} {}", "{unquoted:1}", "{\"version\":1,\"version\":1}"})
    void rejectsEmptyMalformedAndAmbiguousJsonWithoutModifyingIt(String content) throws IOException {
        Path file = directory.resolve("links.json");
        Files.writeString(file, content);
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            assertThrows(ShortenerException.class, repository::load);
            assertEquals(content, Files.readString(file));
        }
    }

    @ParameterizedTest(name = "Повреждение данных: {0}")
    @MethodSource("corruptions")
    void rejectsInvalidStateWithoutDisclosingOwnersOrUrls(String description, Consumer<JsonObject> mutation)
            throws IOException {
        Path file = directory.resolve("links.json");
        try (JsonLinkRepository repository = new JsonLinkRepository(file)) {
            repository.save(sampleState());
            JsonObject document = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            mutation.accept(document);
            String corrupted = document.toString();
            Files.writeString(file, corrupted);
            ShortenerException exception = assertThrows(ShortenerException.class, repository::load);
            assertFalse(exception.getMessage().contains(OWNER.toString()));
            assertFalse(exception.getMessage().contains("example.com"));
            assertEquals(corrupted, Files.readString(file));
        }
    }

    static Stream<Arguments> corruptions() {
        return Stream.of(
                corruption("неподдерживаемая версия", root -> root.addProperty("version", 2)),
                corruption("пропущено поле", root -> root.remove("notifications")),
                corruption("неизвестное поле", root -> root.addProperty("unknown", true)),
                corruption("повтор пользователя", root -> root.getAsJsonArray("users").add(OWNER.toString())),
                corruption("неизвестный текущий пользователь", root -> root.addProperty("currentUser", UUID.randomUUID().toString())),
                corruption("неизвестный владелец", root -> link(root).addProperty("ownerId", UUID.randomUUID().toString())),
                corruption("повтор кода", root -> root.getAsJsonArray("links").add(link(root).deepCopy())),
                corruption("пустой код", root -> link(root).addProperty("code", "")),
                corruption("код с пунктуацией", root -> link(root).addProperty("code", "ab/c")),
                corruption("отрицательные переходы", root -> link(root).addProperty("visits", -1)),
                corruption("переходы больше лимита", root -> link(root).addProperty("visits", 11)),
                corruption("дробные переходы", root -> link(root).addProperty("visits", 1.5)),
                corruption("нулевой лимит", root -> link(root).addProperty("limit", 0)),
                corruption("лимит строкой", root -> link(root).addProperty("limit", "10")),
                corruption("превышение long", root -> link(root).add("limit", JsonParser.parseString("9223372036854775808"))),
                corruption("одинаковые даты", root -> link(root).addProperty("expiresAt", CREATED.toString())),
                corruption("дата не является Instant", root -> link(root).addProperty("createdAt", "tomorrow")),
                corruption("опасная схема", root -> link(root).addProperty("url", "javascript:alert(1)")),
                corruption("относительный URL", root -> link(root).addProperty("url", "/page")),
                corruption("URL null", root -> link(root).add("url", JsonNull.INSTANCE)),
                corruption("активный и удалённый код совпадают", root -> retired(root).addProperty("code", "Abcd1234")),
                corruption("неизвестная причина удаления", root -> retired(root).addProperty("reason", "OTHER")),
                corruption("неизвестный владелец уведомления", root -> root.getAsJsonArray("notifications")
                        .get(0).getAsJsonObject().addProperty("ownerId", UUID.randomUUID().toString())),
                corruption("пустое уведомление", root -> root.getAsJsonArray("notifications").get(0)
                        .getAsJsonObject().getAsJsonArray("messages").add(" "))
        );
    }

    private static Arguments corruption(String description, Consumer<JsonObject> mutation) {
        return Arguments.of(description, mutation);
    }

    private static JsonObject link(JsonObject root) {
        return root.getAsJsonArray("links").get(0).getAsJsonObject();
    }

    private static JsonObject retired(JsonObject root) {
        return root.getAsJsonArray("retired").get(0).getAsJsonObject();
    }

    private static LinkState sampleState() {
        LinkState state = new LinkState();
        state.getUsers().add(OWNER);
        state.getUsers().add(SECOND_OWNER);
        state.setCurrentUser(OWNER);
        state.getLinks().put("Abcd1234", new ShortLink("Abcd1234", OWNER,
                URI.create("https://example.com/page?q=1&lang=ru"), CREATED, EXPIRES, 10, 4));
        state.getRetired().put("Oldx1234", new RetiredLink(SECOND_OWNER, RetiredLink.Reason.EXPIRED, CREATED));
        state.notifyUser(SECOND_OWNER, "Срок действия истёк. Создайте новую ссылку.");
        return state;
    }
}
