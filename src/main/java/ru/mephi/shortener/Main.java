package ru.mephi.shortener;

import ru.mephi.shortener.config.AppConfig;
import ru.mephi.shortener.core.LinkService;
import ru.mephi.shortener.core.ShortenerException;
import ru.mephi.shortener.infra.DesktopBrowserOpener;
import ru.mephi.shortener.infra.ExpirationScheduler;
import ru.mephi.shortener.infra.JsonLinkRepository;
import ru.mephi.shortener.infra.RandomCodeGenerator;
import ru.mephi.shortener.ui.ConsoleApp;

import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        PrintWriter output = new PrintWriter(System.out, true);
        PrintWriter errors = new PrintWriter(System.err, true);
        int exitCode = run(args, output, errors);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static int run(String[] args, PrintWriter output, PrintWriter errors) {
        if (args.length == 1 && args[0].equals("--help")) {
            output.println("Запуск: java -jar target/short-link-service-1.0.0.jar [--config <путь>]");
            output.println("Конфигурация по умолчанию: config/application.properties");
            output.println("После запуска введите help для списка команд.");
            return 0;
        }

        try {
            Path configPath;
            if (args.length == 0) {
                configPath = Path.of("config/application.properties");
            } else if (args.length == 2 && args[0].equals("--config") && !args[1].isBlank()) {
                configPath = Path.of(args[1]);
            } else {
                throw new ShortenerException("Используйте --config <путь> или --help.");
            }

            AppConfig config = AppConfig.load(configPath);
            try (JsonLinkRepository repository = new JsonLinkRepository(config.getDataFile())) {
                LinkService service = new LinkService(repository, new RandomCodeGenerator(),
                        new DesktopBrowserOpener(config.getBrowserCommand()),
                        Clock.systemUTC(), config.getLinkSettings());
                ExpirationScheduler scheduler = new ExpirationScheduler(service,
                        config.getCleanupInterval(), message -> errors.println("Фоновая очистка: " + message));
                try (scheduler) {
                    ConsoleApp app = new ConsoleApp(service,
                            new InputStreamReader(System.in, StandardCharsets.UTF_8), output);
                    app.run();
                }
            }
            return 0;
        } catch (ShortenerException | IllegalArgumentException exception) {
            errors.println("Ошибка: " + exception.getMessage());
            return 1;
        }
    }
}
