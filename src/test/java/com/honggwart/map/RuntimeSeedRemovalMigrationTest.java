package com.honggwart.map;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.honggwart.map.config.TestcontainersConfig;

/** 런타임 프로파일에서는 과거 테스트용 시드가 남지 않는지 검증한다. */
@SpringBootTest(properties = "spring.flyway.placeholders.remove_seed_data=true")
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
class RuntimeSeedRemovalMigrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("새 런타임 DB에는 캠퍼스 시드 데이터가 남지 않는다")
    void runtimeDatabaseStartsWithoutSeedData() {
        assertThat(count("node")).isZero();
        assertThat(count("edge")).isZero();
        assertThat(count("node_alias")).isZero();
        assertThat(count("facility")).isZero();
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
