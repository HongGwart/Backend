package com.honggwart.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.honggwart.map.helper.IntegrationTest;

import co.elastic.clients.elasticsearch.ElasticsearchClient;

/**
 * 검증 인프라 자체가 올바른지 확인하는 테스트.
 *
 * <p>이 테스트가 초록불이어야 이후의 검색·라우팅 통합 테스트를 신뢰할 수 있다.
 * 특히 ES 플러그인 검증은 형식적인 확인이 아니다 — 플러그인이 없으면 SEARCH.md §2의
 * 인덱스 생성이 실패하고 그 원인이 "분석기 이름을 못 찾는다"는 불친절한 오류로 나타난다.
 * 여기서 먼저 걸러 원인 파악 비용을 없앤다.
 */
class ContainerEnvironmentTest extends IntegrationTest {

    @Autowired
    private ElasticsearchClient elasticsearchClient;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Testcontainers ES는 한국어 분석 플러그인을 갖춘 커스텀 이미지로 뜬다")
    void elasticsearchHasKoreanAnalysisPlugins() throws IOException {
        List<String> components = elasticsearchClient.cat().plugins().plugins().stream()
                .map(record -> record.component())
                .toList();

        assertThat(components)
                .as("SEARCH.md §2의 nori_tokenizer·icu_normalizer가 의존하는 플러그인")
                .contains("analysis-nori", "analysis-icu");
    }

    @Test
    @DisplayName("Flyway V1이 컨테이너 DB에 적용되어 도메인 테이블이 만들어진다")
    void flywayAppliesV1OnFreshContainerDatabase() {
        List<String> applied = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class);
        assertThat(applied).contains("1");

        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                String.class);
        assertThat(tables).contains("node", "node_alias", "edge", "facility");
    }

    @Test
    @DisplayName("테스트는 로컬 docker-compose가 아니라 컨테이너 DB를 바라본다")
    void usesEphemeralContainerDatabaseNotLocalCompose() {
        String url = jdbcTemplate.execute(
                (org.springframework.jdbc.core.ConnectionCallback<String>) connection ->
                        connection.getMetaData().getURL());
        // Testcontainers는 매번 임의의 호스트 포트에 매핑한다. 로컬 compose의 고정 포트(5432)를
        // 바라보고 있다면 테스트가 외부 상태에 의존한다는 뜻이므로 실패시킨다.
        assertThat(url).doesNotContain(":5432/");
    }
}
