package ru.mephi.shortener.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.mephi.shortener.core.ShortenerException;

class DesktopBrowserOpenerTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "browser\ncommand", "browser\u0000command"})
    void rejectsInvalidCommandsWithoutLaunchingAProcess(String command) {
        assertThrows(ShortenerException.class, () -> new DesktopBrowserOpener(command));
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:///tmp/file", "javascript:alert(1)", "https://user:password@example.com/", "/page"})
    void rejectsInvalidDestinationsBeforeOpeningABrowser(String value) {
        DesktopBrowserOpener opener = new DesktopBrowserOpener();

        assertThrows(ShortenerException.class, () -> opener.open(URI.create(value)));
    }

    @Test
    void rejectsMissingDestination() {
        assertThrows(ShortenerException.class, () -> new DesktopBrowserOpener().open(null));
    }

    @Test
    void usesWslviewWhenItCanBeLaunched() {
        List<List<String>> commands = new ArrayList<>();
        DesktopBrowserOpener opener = new DesktopBrowserOpener("auto", true, commands::add);

        opener.openWithCommand(URI.create("https://example.org/"));

        assertEquals(List.of(List.of("wslview", "https://example.org/")), commands);
    }

    @Test
    void fallsBackToWindowsHandlerWhenWslviewCannotStart() {
        List<List<String>> commands = new ArrayList<>();
        URI uri = URI.create("https://example.org/?a=1&b=%22hello%22#fragment");
        DesktopBrowserOpener opener = new DesktopBrowserOpener("auto", true, arguments -> {
            commands.add(arguments);
            if (arguments.get(0).equals("wslview")) {
                throw new IOException("Executable unavailable");
            }
        });

        opener.openWithCommand(uri);

        assertEquals(List.of(List.of("wslview", uri.toASCIIString()),
                List.of("rundll32.exe", "url.dll,FileProtocolHandler", uri.toASCIIString())), commands);
    }

    @Test
    void doesNotReplaceAnExplicitExecutableWithTheWindowsHandler() {
        List<List<String>> commands = new ArrayList<>();
        DesktopBrowserOpener opener = new DesktopBrowserOpener("/opt/my browser/browser", true, arguments -> {
            commands.add(arguments);
            throw new IOException("Executable unavailable");
        });

        assertThrows(ShortenerException.class, () -> opener.openWithCommand(URI.create("https://example.org/")));

        assertEquals(List.of(List.of("/opt/my browser/browser", "https://example.org/")), commands);
    }

    @Test
    void reportsAStartedHandlerFailureWithoutOpeningTheUrlAgain() {
        List<List<String>> commands = new ArrayList<>();
        DesktopBrowserOpener opener = new DesktopBrowserOpener("auto", true, arguments -> {
            commands.add(arguments);
            throw new ShortenerException("Nonzero exit status");
        });

        assertThrows(ShortenerException.class, () -> opener.openWithCommand(URI.create("https://example.org/")));

        assertEquals(1, commands.size());
    }

    @Test
    void reportsFailureWhenBothWslHandlersAreUnavailable() {
        List<List<String>> commands = new ArrayList<>();
        DesktopBrowserOpener opener = new DesktopBrowserOpener("auto", true, arguments -> {
            commands.add(arguments);
            throw new IOException("Executable unavailable");
        });

        assertThrows(ShortenerException.class, () -> opener.openWithCommand(URI.create("https://example.org/")));

        assertEquals(2, commands.size());
    }

    @Test
    void preservesInterruptionAfterStartingTheExternalHandler() {
        List<List<String>> commands = new ArrayList<>();
        DesktopBrowserOpener opener = new DesktopBrowserOpener("auto", true, arguments -> {
            commands.add(arguments);
            throw new InterruptedException("Interrupted while waiting for handler");
        });

        try {
            opener.openWithCommand(URI.create("https://example.org/"));

            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, commands.size());
        } finally {
            Thread.interrupted();
        }
    }
}
