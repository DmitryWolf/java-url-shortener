package ru.mephi.shortener.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class LinkState {
    private final Set<UUID> users = new LinkedHashSet<>();
    private final Map<String, ShortLink> links = new LinkedHashMap<>();
    private final Map<String, RetiredLink> retired = new LinkedHashMap<>();
    private final Map<UUID, List<String>> notifications = new LinkedHashMap<>();
    private UUID currentUser;

    public LinkState copy() {
        LinkState result = new LinkState();
        result.users.addAll(users);
        result.links.putAll(links);
        result.retired.putAll(retired);
        notifications.forEach((owner, messages) -> result.notifications.put(owner, new ArrayList<>(messages)));
        result.currentUser = currentUser;
        return result;
    }

    public Set<UUID> getUsers() {
        return users;
    }

    public Map<String, ShortLink> getLinks() {
        return links;
    }

    public Map<String, RetiredLink> getRetired() {
        return retired;
    }

    public Map<UUID, List<String>> getNotifications() {
        return notifications;
    }

    public UUID getCurrentUser() {
        return currentUser;
    }

    public void setCurrentUser(UUID currentUser) {
        this.currentUser = currentUser;
    }

    public void notifyUser(UUID owner, String message) {
        notifications.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(message);
    }
}
