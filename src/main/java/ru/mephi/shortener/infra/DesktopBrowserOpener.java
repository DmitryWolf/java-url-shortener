package ru.mephi.shortener.infra;

import java.awt.Desktop;
import java.awt.AWTError;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import ru.mephi.shortener.core.BrowserOpener;
import ru.mephi.shortener.core.ShortenerException;
import ru.mephi.shortener.core.UrlValidator;

public final class DesktopBrowserOpener implements BrowserOpener {
    private final String command;
    private final boolean wsl;
    private final CommandRunner runner;

    public DesktopBrowserOpener(String command) {
        this(command, System.getenv("WSL_DISTRO_NAME") != null || System.getenv("WSL_INTEROP") != null,
                DesktopBrowserOpener::runCommand);
    }

    DesktopBrowserOpener(String command, boolean wsl, CommandRunner runner) {
        if (command == null || command.isBlank()
                || command.chars().anyMatch(character -> character < 32 || character == 127)) {
            throw new ShortenerException("Некорректная команда браузера.");
        }
        this.command = command.strip();
        this.wsl = wsl;
        this.runner = Objects.requireNonNull(runner);
    }

    public DesktopBrowserOpener() {
        this("auto");
    }

    @Override
    public void open(URI uri) {
        if (uri == null) {
            throw new ShortenerException("Не указан URL для открытия.");
        }
        UrlValidator.parse(uri.toString());
        if ("auto".equals(command) && openWithDesktop(uri)) {
            return;
        }
        openWithCommand(uri);
    }

    void openWithCommand(URI uri) {
        String executable = "auto".equals(command) ? fallbackCommand() : command;
        try {
            try {
                runner.run(List.of(executable, uri.toASCIIString()));
            } catch (IOException exception) {
                if (!("auto".equals(command) && wsl)) {
                    throw exception;
                }
                runner.run(List.of("rundll32.exe", "url.dll,FileProtocolHandler", uri.toASCIIString()));
            }
        } catch (IOException | SecurityException exception) {
            throw new ShortenerException("Не удалось запустить браузер. Укажите исполняемый файл в browser.command.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void runCommand(List<String> arguments) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(arguments)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() != 0) {
            throw new ShortenerException("Не удалось открыть браузер. Проверьте графическую среду и browser.command.");
        }
    }

    private boolean openWithDesktop(URI uri) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri);
                return true;
            }
        } catch (IOException | UnsupportedOperationException | SecurityException | AWTError exception) {
            return false;
        }
        return false;
    }

    private String fallbackCommand() {
        if (wsl) {
            return "wslview";
        }
        String operatingSystem = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (operatingSystem.contains("mac")) {
            return "open";
        }
        if (operatingSystem.contains("linux") || operatingSystem.contains("unix")) {
            return "xdg-open";
        }
        throw new ShortenerException("Desktop недоступен. Укажите путь к браузеру в browser.command.");
    }

    @FunctionalInterface
    interface CommandRunner {
        void run(List<String> arguments) throws IOException, InterruptedException;
    }
}
