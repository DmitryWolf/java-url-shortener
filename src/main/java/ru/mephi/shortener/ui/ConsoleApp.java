package ru.mephi.shortener.ui;

import ru.mephi.shortener.core.LinkService;
import ru.mephi.shortener.core.ShortLink;
import ru.mephi.shortener.core.ShortenerException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class ConsoleApp {
    private final LinkService service;
    private final BufferedReader input;
    private final PrintWriter output;

    public ConsoleApp(LinkService service, Reader input, PrintWriter output) {
        this.service = Objects.requireNonNull(service);
        this.input = new BufferedReader(Objects.requireNonNull(input));
        this.output = Objects.requireNonNull(output);
    }

    public void run() {
        output.println("Сервис коротких ссылок");
        output.println("Введите help для справки. Команда exit завершает работу.");
        output.println("Короткие URL открываются командами этой программы.");
        showUser();

        while (true) {
            try {
                showNotifications(false);
            } catch (ShortenerException exception) {
                output.println("Ошибка: " + exception.getMessage());
            }
            output.print("> ");
            output.flush();

            String line;
            try {
                line = input.readLine();
            } catch (IOException exception) {
                throw new ShortenerException("Не удалось прочитать команду.", exception);
            }
            if (line == null) {
                output.println();
                break;
            }
            if (line.isBlank()) {
                output.println("Введите команду. Список команд: help.");
                continue;
            }

            try {
                if (!execute(line.strip().split("\\s+"))) {
                    break;
                }
            } catch (ShortenerException exception) {
                output.println("Ошибка: " + exception.getMessage());
            }
        }

        output.println("Работа завершена.");
        output.flush();
    }

    private boolean execute(String[] arguments) {
        String command = arguments[0].toLowerCase(Locale.ROOT);
        switch (command) {
            case "create":
                requireCount(arguments, 2, 3, "create <URL> [лимит]");
                Long limit = arguments.length == 3 ? parseLimit(arguments[2]) : null;
                ShortLink created = service.create(arguments[1], limit);
                output.println("Ссылка создана: " + service.shortUrl(created));
                showUser();
                showLink(created);
                break;
            case "open":
                requireCount(arguments, 2, 2, "open <код или короткий URL>");
                open(arguments[1]);
                break;
            case "list":
                requireCount(arguments, 1, 1, "list");
                List<ShortLink> links = service.list();
                if (links.isEmpty()) {
                    output.println("У текущего пользователя нет действующих ссылок.");
                } else {
                    output.println("Ссылки текущего пользователя:");
                    for (ShortLink link : links) {
                        output.println(service.shortUrl(link) + " -> " + link.getUrl()
                                + " | переходы: " + link.getVisits() + "/" + link.getLimit()
                                + " | срок: " + link.getExpiresAt());
                    }
                }
                break;
            case "info":
                requireCount(arguments, 2, 2, "info <код или короткий URL>");
                showLink(service.info(arguments[1]));
                break;
            case "set-limit":
                requireCount(arguments, 3, 3, "set-limit <код или короткий URL> <лимит>");
                ShortLink limited = service.setLimit(arguments[1], parseLimit(arguments[2]));
                output.println("Лимит изменён. Счётчик переходов сохранён.");
                showLink(limited);
                break;
            case "set-url":
                requireCount(arguments, 3, 3, "set-url <код или короткий URL> <новый URL>");
                ShortLink redirected = service.setUrl(arguments[1], arguments[2]);
                output.println("Адрес назначения изменён.");
                showLink(redirected);
                break;
            case "delete":
                requireCount(arguments, 2, 2, "delete <код или короткий URL>");
                service.delete(arguments[1]);
                output.println("Ссылка удалена.");
                break;
            case "user":
                requireCount(arguments, 1, 1, "user");
                showUser();
                break;
            case "use":
                requireCount(arguments, 2, 2, "use <UUID>");
                service.useUser(arguments[1]);
                showUser();
                break;
            case "new-user":
                requireCount(arguments, 1, 1, "new-user");
                service.newUser();
                output.println("Новая сессия. UUID появится после первой успешной команды create.");
                break;
            case "notifications":
                requireCount(arguments, 1, 1, "notifications");
                showNotifications(true);
                break;
            case "help":
                requireCount(arguments, 1, 1, "help");
                showHelp();
                break;
            case "exit":
                requireCount(arguments, 1, 1, "exit");
                return false;
            default:
                if (arguments.length == 1 && arguments[0].contains("://")) {
                    open(arguments[0]);
                } else {
                    throw new ShortenerException("Неизвестная команда. Введите help для справки.");
                }
        }
        return true;
    }

    private void open(String reference) {
        ShortLink link = service.open(reference);
        output.println("Открыто в браузере: " + link.getUrl());
        output.println("Переходы: " + link.getVisits() + "/" + link.getLimit());
    }

    private void showUser() {
        Optional<UUID> user = service.currentUser();
        if (user.isPresent()) {
            output.println("Текущий UUID: " + user.get());
        } else {
            output.println("Пользователь не выбран. Создайте ссылку или выполните use <UUID>.");
        }
    }

    private void showLink(ShortLink link) {
        output.println("Короткий URL: " + service.shortUrl(link));
        output.println("Исходный URL: " + link.getUrl());
        output.println("Переходы: " + link.getVisits() + "/" + link.getLimit());
        output.println("Создана: " + link.getCreatedAt());
        output.println("Действует до: " + link.getExpiresAt());
    }

    private void showNotifications(boolean explicit) {
        List<String> notifications = service.drainNotifications();
        if (notifications.isEmpty() && explicit) {
            output.println("Новых уведомлений нет.");
        }
        for (String notification : notifications) {
            output.println("Уведомление: " + notification);
        }
    }

    private void showHelp() {
        output.println("create <URL> [лимит]               создать ссылку");
        output.println("open <код или короткий URL>        открыть адрес в браузере");
        output.println("<полный короткий URL>              открыть без команды open");
        output.println("list                              показать свои ссылки");
        output.println("info <код или короткий URL>        показать сведения о своей ссылке");
        output.println("set-limit <ссылка> <лимит>          изменить лимит без сброса переходов");
        output.println("set-url <ссылка> <новый URL>        изменить адрес назначения");
        output.println("delete <код или короткий URL>      удалить свою ссылку");
        output.println("user                              показать текущий UUID");
        output.println("use <UUID>                        выбрать известного пользователя");
        output.println("new-user                          начать новую сессию");
        output.println("notifications                     показать новые уведомления");
        output.println("help                              показать справку");
        output.println("exit                              завершить работу");
        output.println("Пример создания: create https://example.org/article 5");
        output.println("Пример открытия: open AbCd1234");
        output.println("Код в примере условный; используйте код, полученный при создании.");
        output.println("UUID служит идентификатором пользователя, пароль и авторизация не предусмотрены.");
    }

    private static void requireCount(String[] arguments, int minimum, int maximum, String usage) {
        if (arguments.length < minimum || arguments.length > maximum) {
            throw new ShortenerException("Формат команды: " + usage);
        }
    }

    private static long parseLimit(String input) {
        try {
            return Long.parseLong(input);
        } catch (NumberFormatException exception) {
            throw new ShortenerException("Лимит должен быть целым числом.");
        }
    }
}
