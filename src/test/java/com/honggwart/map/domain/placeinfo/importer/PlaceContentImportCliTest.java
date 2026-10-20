package com.honggwart.map.domain.placeinfo.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlaceContentImportCliTest {
    @TempDir Path directory;

    @Test
    void strictJsonRejectsUnknownAndDuplicateFieldsAndCoercedIds() throws Exception {
        for (String invalid : new String[] {
                "{\"buildings\":{\"T\":1},\"unexpected\":true}",
                "{\"buildings\":{\"T\":1,\"T\":2}}",
                "{\"buildings\":{\"T\":1.5}}",
                "{\"buildings\":{\"T\":\"1\"}}"
        }) {
            Path file = directory.resolve("invalid.json");
            Files.writeString(file, invalid);
            assertThatThrownBy(() -> PlaceContentImportCli.read(file, BuildingBindings.class)).isInstanceOf(Exception.class);
        }
    }

    @Test
    void nullBindingIsPreservedForValidationAndSourceIsParsedWithoutInventingText() throws Exception {
        Path file = directory.resolve("bindings.json");
        Files.writeString(file, "{\"buildings\":{\"T\":null}}");
        assertThat(PlaceContentImportCli.read(file, BuildingBindings.class).buildings()).containsEntry("T", null);
        Path source = directory.resolve("source.json");
        Files.writeString(source, "{\"sourceUrl\":\"https://www.notion.so/source\",\"sourceVersion\":\"1\",\"buildings\":[{\"buildingCode\":\"T\",\"buildingName\":\"공학관\"}],\"facilities\":[]}");
        assertThat(PlaceContentImportCli.read(source, PlaceContentDocument.class).buildings().getFirst().introduction()).isNull();
    }

    @Test
    void helpAndInvalidInputDoNotConnectOrPrintCredentials() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(output);
        assertThat(PlaceContentImportCli.run(new String[] {"--help"}, Map.of(), stream, stream)).isZero();
        Map<String, String> secrets = Map.of("CONTENT_IMPORT_JDBC_URL", "jdbc:postgresql://private-host:5432/db", "CONTENT_IMPORT_DB_USER", "private-user", "CONTENT_IMPORT_DB_PASSWORD", "private-password");
        assertThat(PlaceContentImportCli.run(new String[] {"--source", "missing"}, secrets, stream, stream)).isEqualTo(2);
        assertThat(output.toString()).doesNotContain("private-host", "private-user", "private-password");
    }
}
