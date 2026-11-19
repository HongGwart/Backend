package com.honggwart.map.global.property;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** R2 credentials deliberately have no generated toString implementation. */
@ConfigurationProperties(prefix = "storage.r2")
public final class R2StorageProperties {
    private final URI endpoint;
    private final String bucket;
    private final String accessKeyId;
    private final String secretAccessKey;
    private final Duration downloadUrlTtl;

    public R2StorageProperties(URI endpoint, String bucket, String accessKeyId,
                              String secretAccessKey, Duration downloadUrlTtl) {
        if (endpoint == null || endpoint.getHost() == null
                || !("https".equalsIgnoreCase(endpoint.getScheme()) || "http".equalsIgnoreCase(endpoint.getScheme()))
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("storage.r2.endpoint must be an HTTP(S) S3 API endpoint");
        }
        requireValue(bucket, "bucket");
        requireValue(accessKeyId, "access-key-id");
        requireValue(secretAccessKey, "secret-access-key");
        if (downloadUrlTtl == null || downloadUrlTtl.getNano() != 0
                || downloadUrlTtl.compareTo(Duration.ofSeconds(1)) < 0
                || downloadUrlTtl.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("storage.r2.download-url-ttl must be whole seconds between 1s and 7d");
        }
        this.endpoint = endpoint;
        this.bucket = bucket;
        this.accessKeyId = accessKeyId;
        this.secretAccessKey = secretAccessKey;
        this.downloadUrlTtl = downloadUrlTtl;
    }

    private static void requireValue(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("storage.r2." + property + " is required");
        }
    }

    public URI getEndpoint() { return endpoint; }
    public String getBucket() { return bucket; }
    public String getAccessKeyId() { return accessKeyId; }
    public String getSecretAccessKey() { return secretAccessKey; }
    public Duration getDownloadUrlTtl() { return downloadUrlTtl; }
}
