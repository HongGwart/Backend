package com.honggwart.map.domain.placeinfo.importer;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.datasource.DriverManagerDataSource;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/** Standalone JDBC command: never calls SpringApplication.run or Flyway. */
public final class PlaceContentImportCli {
    private static final long MAX_SOURCE_BYTES = 5 * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    private PlaceContentImportCli() {}

    public static void main(String[] args) {
        System.exit(run(args, System.getenv(), System.out, System.err));
    }

    static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        if (args.length == 1 && "--help".equals(args[0])) {
            out.println("Usage: import-place-content --source FILE --bindings FILE [--apply]");
            out.println("Default: dry-run. Requires CONTENT_IMPORT_JDBC_URL, CONTENT_IMPORT_DB_USER, CONTENT_IMPORT_DB_PASSWORD. V8 must already be applied.");
            return 0;
        }
        Arguments arguments;
        PlaceContentDocument source;
        BuildingBindings bindings;
        try {
            arguments = parseArguments(args);
            source = read(arguments.source(), PlaceContentDocument.class);
            bindings = read(arguments.bindings(), BuildingBindings.class);
        } catch (Exception exception) {
            // Parser errors can quote complete input lines. Never forward them to logs.
            err.println("Invalid arguments or JSON files. Use --source FILE --bindings FILE [--apply]; unknown/duplicate fields and non-integer IDs are rejected.");
            return 2;
        }
        String url = environment.get("CONTENT_IMPORT_JDBC_URL");
        String user = environment.get("CONTENT_IMPORT_DB_USER");
        String password = environment.get("CONTENT_IMPORT_DB_PASSWORD");
        if (url == null || !url.startsWith("jdbc:postgresql:") || user == null || user.isBlank() || password == null || password.isEmpty()) {
            err.println("Set CONTENT_IMPORT_JDBC_URL (PostgreSQL), CONTENT_IMPORT_DB_USER and CONTENT_IMPORT_DB_PASSWORD. Connection settings are never printed.");
            return 2;
        }
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, user, password);
        try {
            ImportReport report = new PlaceContentImportService(dataSource).importContent(source, bindings, arguments.apply());
            out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
            return report.valid() ? 0 : 1;
        } catch (RuntimeException exception) {
            // JDBC exceptions may contain the URL, credentials or SQL values.
            // TransactionTemplate rolls back before this sanitized error is emitted.
            err.println("Content import failed; no partial import was committed. Check database connectivity/schema and concurrent changes, then rerun a dry-run. Connection details are omitted.");
            return 3;
        }
    }

    static <T> T read(Path path, Class<T> type) throws Exception {
        if (!Files.isRegularFile(path) || Files.size(path) > MAX_SOURCE_BYTES) throw new IllegalArgumentException();
        return JSON.readValue(Files.readString(path), type);
    }

    private static Arguments parseArguments(String[] args) {
        Map<String, String> files = new HashMap<>();
        boolean apply = false;
        for (int i = 0; i < args.length; i++) {
            if ("--apply".equals(args[i])) {
                if (apply) throw new IllegalArgumentException();
                apply = true;
            } else {
                String key = args[i];
                if (!List.of("--source", "--bindings").contains(key) || files.containsKey(key) || ++i == args.length) throw new IllegalArgumentException();
                files.put(key, args[i]);
            }
        }
        if (files.size() != 2) throw new IllegalArgumentException();
        return new Arguments(Path.of(files.get("--source")), Path.of(files.get("--bindings")), apply);
    }

    private record Arguments(Path source, Path bindings, boolean apply) {}
}
