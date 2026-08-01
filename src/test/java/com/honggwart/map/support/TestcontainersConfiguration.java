package com.honggwart.map.support;

import java.nio.file.Path;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

/**
 * 통합 테스트용 컨테이너 정의.
 *
 * <p><b>ES는 순정 이미지를 쓰지 않는다.</b> SEARCH.md §2의 인덱스 settings가
 * {@code icu_normalizer}(analysis-icu)와 {@code nori_tokenizer}(analysis-nori)에 의존하므로
 * 순정 elasticsearch:8.13.0으로는 인덱스 생성 단계에서 바로 실패한다. 로컬 docker-compose와
 * <b>동일한 커스텀 이미지</b>를 써야만 통합 테스트가 실제 운영 동작을 검증하게 된다 —
 * 두 환경의 분석기가 갈리면 테스트가 통과해도 아무것도 보장하지 못한다.
 *
 * <p>이미지는 {@code docker/elasticsearch/Dockerfile}에서 직접 빌드한다. 사전에
 * {@code docker compose build}를 돌려야 한다는 암묵적 전제를 없애 {@code ./gradlew test}만으로
 * 테스트가 자립하도록 하기 위함이다(CI 포함). 태그가 고정되어 있고 도커 레이어 캐시가 있어
 * 두 번째 실행부터는 빌드 비용이 사실상 0이다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    /** docker-compose.yml의 elasticsearch 서비스와 동일한 태그. 두 환경이 같은 이미지를 공유한다. */
    private static final String ES_IMAGE_TAG = "honggwart/elasticsearch-nori:9.2.8";

    private static final Path ES_DOCKERFILE = Path.of("docker", "elasticsearch", "Dockerfile");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        // Testcontainers 2.x의 PostgreSQLContainer는 self-type 제네릭이 없다(1.x의 <SELF>가 사라짐).
        return new PostgreSQLContainer(DockerImageName.parse("postgres:16"))
                .withDatabaseName("honggwart")
                .withUsername("honggwart")
                .withPassword("honggwart");
    }

    @Bean
    @ServiceConnection
    ElasticsearchContainer elasticsearchContainer() {
        return new ElasticsearchContainer(customElasticsearchImage())
                // 로컬 compose와 동일 조건. 1차 프로토타입은 인증을 쓰지 않는다.
                .withEnv("xpack.security.enabled", "false")
                .withEnv("discovery.type", "single-node")
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m");
    }

    private static DockerImageName customElasticsearchImage() {
        String built = new ImageFromDockerfile(ES_IMAGE_TAG, false)
                .withDockerfile(ES_DOCKERFILE)
                .get();
        // Testcontainers는 ElasticsearchContainer에 공식 ES 이미지만 허용하므로,
        // 커스텀 태그가 그 파생임을 명시해준다.
        return DockerImageName.parse(built)
                .asCompatibleSubstituteFor("docker.elastic.co/elasticsearch/elasticsearch");
    }
}
