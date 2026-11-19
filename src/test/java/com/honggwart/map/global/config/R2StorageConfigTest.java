package com.honggwart.map.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME;

import com.honggwart.map.global.property.R2StorageProperties;
import com.honggwart.map.infra.storage.client.R2StorageClient;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

class R2StorageConfigTest {
    private static final Map<String, Object> R2_ENV = Map.of(
            "R2_ENDPOINT", "https://account.r2.cloudflarestorage.com",
            "R2_BUCKET", "configured-photos",
            "R2_ACCESS_KEY_ID", "configured-access-key",
            "R2_SECRET_ACCESS_KEY", "configured-secret-key");

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void usesEnvironmentSettingsAndDefaultTtl(String profile) {
        runner(profile, R2_ENV).run(context -> {
            assertThat(context).hasNotFailed();
            var result = context.getBean(R2StorageClient.class).generateDownloadUrl("photo.jpg");
            assertThat(result.url()).startsWith("https://account.r2.cloudflarestorage.com/configured-photos/photo.jpg?")
                    .contains("X-Amz-Credential=configured-access-key%2F", "X-Amz-Expires=900");
            assertThat(context.getBean(R2StorageProperties.class).toString()).doesNotContain("configured-secret-key");
        });
    }

    @Test
    void providesLocalDefaultsWhenNoProfileOrCredentialsAreSet() {
        runner(null, Map.of()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(R2StorageClient.class).generateDownloadUrl("photo.jpg").url())
                    .startsWith("https://r2.local.invalid/local-photos/photo.jpg?");
        });
    }

    @Test
    void letsLocalDevelopersOverrideDummySettings() {
        runner("local", R2_ENV).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(R2StorageClient.class).generateDownloadUrl("photo.jpg").url())
                    .startsWith("https://account.r2.cloudflarestorage.com/configured-photos/photo.jpg?");
        });
    }

    @Test
    void isolatesTestsFromR2EnvironmentSettings() {
        Map<String, Object> env = new HashMap<>(R2_ENV);
        env.put("R2_DOWNLOAD_URL_TTL", "1h");
        runner("test", env).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(R2StorageClient.class).generateDownloadUrl("photo.jpg").url())
                    .startsWith("https://r2.test.invalid/test-photos/photo.jpg?")
                    .contains("X-Amz-Credential=test-access-key%2F", "X-Amz-Expires=900");
        });
    }

    @Test
    void supportsConfiguredTtlAndBrowserExecutableGetRequests() {
        Map<String, Object> env = new HashMap<>(R2_ENV);
        env.put("R2_DOWNLOAD_URL_TTL", "1h");
        runner("dev", env).run(context -> {
            assertThat(context).hasNotFailed();
            R2StorageProperties properties = context.getBean(R2StorageProperties.class);
            var signed = context.getBean(S3Presigner.class).presignGetObject(GetObjectPresignRequest.builder()
                    .getObjectRequest(GetObjectRequest.builder().bucket(properties.getBucket()).key("photo.jpg").build())
                    .signatureDuration(properties.getDownloadUrlTtl()).build());
            assertThat(signed.httpRequest().method().name()).isEqualTo("GET");
            assertThat(signed.isBrowserExecutable()).isTrue();
            assertThat(signed.signedHeaders()).containsOnlyKeys("host");
            assertThat(signed.url().toString()).contains("X-Amz-Expires=3600");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"R2_ENDPOINT", "R2_BUCKET", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY"})
    void requiresAllConnectionSettingsOutsideLocalAndTest(String missing) {
        Map<String, Object> env = new HashMap<>(R2_ENV);
        env.remove(missing);
        String expectedError = Map.of(
                "R2_ENDPOINT", "storage.r2.endpoint must be an HTTP(S) S3 API endpoint",
                "R2_BUCKET", "storage.r2.bucket is required",
                "R2_ACCESS_KEY_ID", "storage.r2.access-key-id is required",
                "R2_SECRET_ACCESS_KEY", "storage.r2.secret-access-key is required").get(missing);
        runner("prod", env).run(context -> {
            assertThat(context).hasFailed();
            // A missing String env must fail validation, never be accepted as a literal ${R2_...} key.
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasStackTraceContaining(expectedError);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "-1s", "8d", "1500ms"})
    void rejectsTtlThatCannotBeRepresentedByAnR2PresignedUrl(String ttl) {
        Map<String, Object> env = new HashMap<>(R2_ENV);
        env.put("R2_DOWNLOAD_URL_TTL", ttl);
        runner("dev", env).run(context -> assertThat(context).hasFailed());
    }

    private static ApplicationContextRunner runner(String profile, Map<String, Object> env) {
        ApplicationContextRunner runner = new ApplicationContextRunner(() -> context(env))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(R2StorageConfig.class, R2StorageClient.class);
        return profile == null ? runner : runner.withPropertyValues("spring.profiles.active=" + profile);
    }

    private static AnnotationConfigApplicationContext context(Map<String, Object> env) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().replace(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.setEnvironment(environment);
        return context;
    }
}
