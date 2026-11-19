package com.honggwart.map.infra.storage.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.honggwart.map.global.config.R2StorageConfig;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.global.property.R2StorageProperties;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

class R2StorageClientTest {
    private final R2StorageProperties properties = new R2StorageProperties(
            URI.create("https://r2.unit.invalid"), "unit-photos", "unit-access-key", "unit-secret-key",
            Duration.ofMinutes(15));
    private final S3Presigner presigner = new R2StorageConfig().s3Presigner(properties);
    private final R2StorageClient client = new R2StorageClient(presigner, properties);

    @AfterEach
    void closePresigner() {
        presigner.close();
    }

    @Test
    void createsAGetUrlWithoutAnR2ConnectionOrAdditionalHeaders() {
        Instant before = Instant.now();

        var result = client.generateDownloadUrl("buildings/R/not-uploaded.jpg");

        URI uri = URI.create(result.url());
        Map<String, String> query = query(uri);
        assertThat(uri.getHost()).isEqualTo("r2.unit.invalid");
        assertThat(uri.getPath()).isEqualTo("/unit-photos/buildings/R/not-uploaded.jpg");
        assertThat(query.get("X-Amz-Credential")).startsWith("unit-access-key/")
                .endsWith("/auto/s3/aws4_request");
        assertThat(query.get("X-Amz-SignedHeaders")).isEqualTo("host");
        assertThat(query.get("X-Amz-Expires")).isEqualTo("900");
        assertThat(query.get("X-Amz-Signature")).matches("[0-9a-f]{64}");
        assertThat(result.url()).doesNotContain("checksum", "unit-secret-key");
        assertThat(result.expiresAt()).isBetween(before.minusSeconds(1).plusSeconds(900), Instant.now().plusSeconds(900));

        Instant signedAt = Instant.from(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                .withZone(ZoneOffset.UTC).parse(query.get("X-Amz-Date")));
        assertThat(result.expiresAt().truncatedTo(ChronoUnit.SECONDS)).isEqualTo(signedAt.plusSeconds(900));
    }

    @ParameterizedTest
    @ValueSource(strings = {"건물 사진/R동/정문 + 별관%?#.jpg", " leading and trailing .png ", "photos/100%25+space image.jpg"})
    void preservesTheOriginalKeyAndLetsTheSdkEncodeItOnce(String objectKey) {
        URI uri = URI.create(client.generateDownloadUrl(objectKey).url());

        assertThat(uri.getPath()).isEqualTo("/unit-photos/" + objectKey);
        assertThat(uri.getFragment()).isNull();
        assertThat(query(uri).get("X-Amz-SignedHeaders")).isEqualTo("host");
        if (objectKey.contains("+")) assertThat(uri.getRawPath()).contains("%2B");
        if (objectKey.contains("%")) assertThat(uri.getRawPath()).contains("%25");
        if (objectKey.contains("?")) assertThat(uri.getRawPath()).contains("%3F");
        if (objectKey.contains("#")) assertThat(uri.getRawPath()).contains("%23");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\t\n"})
    void rejectsBlankKeys(String objectKey) {
        assertThatThrownBy(() -> client.generateDownloadUrl(objectKey))
                .isInstanceOfSatisfying(CustomException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }

    @Test
    void convertsSdkFailuresWithoutReturningCredentialsOrInternalMessages() {
        S3Presigner failing = mock(S3Presigner.class);
        when(failing.presignGetObject(any(GetObjectPresignRequest.class)))
                .thenThrow(SdkClientException.create("internal details and unit-secret-key"));

        assertThatThrownBy(() -> new R2StorageClient(failing, properties).generateDownloadUrl("image.jpg"))
                .isInstanceOfSatisfying(CustomException.class, exception -> {
                    assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.STORAGE_PRESIGN_FAILED);
                    assertThat(exception.getMessage()).isEqualTo(ErrorCode.STORAGE_PRESIGN_FAILED.getMessage())
                            .doesNotContain("unit-secret-key", "internal details");
                });
    }

    private static Map<String, String> query(URI uri) {
        return Arrays.stream(uri.getRawQuery().split("&"))
                .map(part -> part.split("=", 2))
                .collect(Collectors.toMap(parts -> decode(parts[0]), parts -> decode(parts[1])));
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
