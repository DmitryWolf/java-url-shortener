package ru.mephi.shortener.infra;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ru.mephi.shortener.core.LinkRepository;
import ru.mephi.shortener.core.LinkState;
import ru.mephi.shortener.core.RetiredLink;
import ru.mephi.shortener.core.ShortLink;
import ru.mephi.shortener.core.ShortenerException;
import ru.mephi.shortener.core.UrlValidator;

public final class JsonLinkRepository implements LinkRepository {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create();
    private final Path file;
    private FileChannel lockChannel;
    private FileLock lock;
    private boolean closed;

    public JsonLinkRepository(Path file) {
        if (file == null || file.toAbsolutePath().normalize().getFileName() == null) {
            throw new ShortenerException("Укажите путь к файлу данных.");
        }
        this.file = file.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.file.getParent());
            Path lockFile = this.file.resolveSibling(this.file.getFileName() + ".lock");
            lockChannel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lock = lockChannel.tryLock();
            if (lock == null) {
                closeLockChannel();
                throw new ShortenerException("Хранилище занято другим экземпляром приложения.");
            }
        } catch (OverlappingFileLockException exception) {
            closeLockChannel();
            throw new ShortenerException("Хранилище занято другим экземпляром приложения.");
        } catch (IOException | SecurityException exception) {
            closeLockChannel();
            throw new ShortenerException("Не удалось открыть и заблокировать хранилище.");
        }
    }

    @Override
    public synchronized LinkState load() {
        requireOpen();
        if (Files.notExists(file)) {
            return new LinkState();
        }
        try (JsonReader reader = new JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            reader.setLenient(false);
            JsonElement document = readElement(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException();
            }
            return decode(document);
        } catch (IOException | RuntimeException exception) {
            throw new ShortenerException("Файл данных повреждён, недоступен или имеет неподдерживаемый формат. Данные не изменены.");
        }
    }

    @Override
    public synchronized void save(LinkState state) {
        requireOpen();
        byte[] bytes;
        try {
            JsonObject document = encode(state);
            decode(document);
            bytes = (GSON.toJson(document) + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException exception) {
            throw new ShortenerException("Невозможно сохранить некорректное состояние. Данные не изменены.");
        }
        Path temporary = null;
        try {
            temporary = Files.createTempFile(file.getParent(), "links-" + file.getFileName() + ".", ".tmp");
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | SecurityException exception) {
            throw new ShortenerException("Не удалось атомарно сохранить данные. Предыдущий файл не заменён.");
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | SecurityException exception) {
                    temporary.toFile().deleteOnExit();
                }
            }
        }
    }

    private static JsonElement readElement(JsonReader reader, int depth) throws IOException {
        if (depth > 32) {
            throw new IllegalArgumentException();
        }
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                JsonObject object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (object.has(name)) {
                        throw new IllegalArgumentException();
                    }
                    object.add(name, readElement(reader, depth + 1));
                }
                reader.endObject();
                return object;
            case BEGIN_ARRAY:
                JsonArray array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    array.add(readElement(reader, depth + 1));
                }
                reader.endArray();
                return array;
            case STRING:
                return new JsonPrimitive(reader.nextString());
            case NUMBER:
                return new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN:
                return new JsonPrimitive(reader.nextBoolean());
            case NULL:
                reader.nextNull();
                return JsonNull.INSTANCE;
            default:
                throw new IllegalArgumentException();
        }
    }

    private static LinkState decode(JsonElement document) {
        JsonObject root = object(document, "version", "users", "currentUser", "links", "retired", "notifications");
        if (number(root.get("version")) != 1) {
            throw new IllegalArgumentException();
        }
        LinkState state = new LinkState();
        for (JsonElement user : array(root.get("users"))) {
            if (!state.getUsers().add(uuid(user))) {
                throw new IllegalArgumentException();
            }
        }
        if (!root.get("currentUser").isJsonNull()) {
            state.setCurrentUser(owner(root.get("currentUser"), state));
        }
        for (JsonElement element : array(root.get("links"))) {
            JsonObject value = object(element, "code", "ownerId", "url", "createdAt", "expiresAt", "limit", "visits");
            String code = code(value.get("code"));
            UUID owner = owner(value.get("ownerId"), state);
            Instant created = instant(value.get("createdAt"));
            Instant expires = instant(value.get("expiresAt"));
            long limit = number(value.get("limit"));
            long visits = number(value.get("visits"));
            if (!created.isBefore(expires) || limit <= 0 || limit > 1_000_000_000L || visits < 0 || visits > limit) {
                throw new IllegalArgumentException();
            }
            ShortLink link = new ShortLink(code, owner, UrlValidator.parse(string(value.get("url"))),
                    created, expires, limit, visits);
            if (state.getLinks().putIfAbsent(code, link) != null) {
                throw new IllegalArgumentException();
            }
        }
        for (JsonElement element : array(root.get("retired"))) {
            JsonObject value = object(element, "code", "ownerId", "reason", "retiredAt");
            String code = code(value.get("code"));
            RetiredLink link = new RetiredLink(owner(value.get("ownerId"), state),
                    RetiredLink.Reason.valueOf(string(value.get("reason"))), instant(value.get("retiredAt")));
            if (state.getLinks().containsKey(code) || state.getRetired().putIfAbsent(code, link) != null) {
                throw new IllegalArgumentException();
            }
        }
        for (JsonElement element : array(root.get("notifications"))) {
            JsonObject value = object(element, "ownerId", "messages");
            UUID owner = owner(value.get("ownerId"), state);
            List<String> messages = new ArrayList<>();
            for (JsonElement message : array(value.get("messages"))) {
                String text = string(message);
                if (text.isBlank()) {
                    throw new IllegalArgumentException();
                }
                messages.add(text);
            }
            if (state.getNotifications().putIfAbsent(owner, messages) != null) {
                throw new IllegalArgumentException();
            }
        }
        return state;
    }

    private static JsonObject encode(LinkState state) {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonArray users = new JsonArray();
        state.getUsers().forEach(user -> users.add(user.toString()));
        root.add("users", users);
        root.addProperty("currentUser", state.getCurrentUser() == null ? null : state.getCurrentUser().toString());
        JsonArray links = new JsonArray();
        for (Map.Entry<String, ShortLink> entry : state.getLinks().entrySet()) {
            ShortLink link = entry.getValue();
            if (!entry.getKey().equals(link.getCode())) {
                throw new IllegalArgumentException();
            }
            JsonObject value = new JsonObject();
            value.addProperty("code", link.getCode());
            value.addProperty("ownerId", link.getOwnerId().toString());
            value.addProperty("url", link.getUrl().toString());
            value.addProperty("createdAt", link.getCreatedAt().toString());
            value.addProperty("expiresAt", link.getExpiresAt().toString());
            value.addProperty("limit", link.getLimit());
            value.addProperty("visits", link.getVisits());
            links.add(value);
        }
        root.add("links", links);
        JsonArray retired = new JsonArray();
        state.getRetired().forEach((code, link) -> {
            JsonObject value = new JsonObject();
            value.addProperty("code", code);
            value.addProperty("ownerId", link.getOwnerId().toString());
            value.addProperty("reason", link.getReason().name());
            value.addProperty("retiredAt", link.getRetiredAt().toString());
            retired.add(value);
        });
        root.add("retired", retired);
        JsonArray notifications = new JsonArray();
        state.getNotifications().forEach((owner, messages) -> {
            JsonObject value = new JsonObject();
            value.addProperty("ownerId", owner.toString());
            JsonArray texts = new JsonArray();
            messages.forEach(texts::add);
            value.add("messages", texts);
            notifications.add(value);
        });
        root.add("notifications", notifications);
        return root;
    }

    private static JsonObject object(JsonElement element, String... fields) {
        if (element == null || !element.isJsonObject() || !element.getAsJsonObject().keySet().equals(Set.of(fields))) {
            throw new IllegalArgumentException();
        }
        return element.getAsJsonObject();
    }

    private static JsonArray array(JsonElement element) {
        if (element == null || !element.isJsonArray()) {
            throw new IllegalArgumentException();
        }
        return element.getAsJsonArray();
    }

    private static String string(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException();
        }
        return element.getAsString();
    }

    private static long number(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException();
        }
        return element.getAsBigDecimal().longValueExact();
    }

    private static UUID uuid(JsonElement element) {
        String value = string(element);
        UUID uuid = UUID.fromString(value);
        if (!uuid.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException();
        }
        return uuid;
    }

    private static UUID owner(JsonElement element, LinkState state) {
        UUID uuid = uuid(element);
        if (!state.getUsers().contains(uuid)) {
            throw new IllegalArgumentException();
        }
        return uuid;
    }

    private static String code(JsonElement element) {
        String value = string(element);
        if (!value.matches("[A-Za-z0-9]{4,32}")) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static Instant instant(JsonElement element) {
        return Instant.parse(string(element));
    }

    private void requireOpen() {
        if (closed) {
            throw new ShortenerException("Хранилище уже закрыто.");
        }
    }

    private void closeLockChannel() {
        if (lockChannel != null) {
            try {
                lockChannel.close();
            } catch (IOException exception) {
                return;
            }
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            try {
                lock.release();
                lockChannel.close();
            } catch (IOException exception) {
                closeLockChannel();
                throw new ShortenerException("Не удалось корректно закрыть хранилище.");
            }
        }
    }
}
