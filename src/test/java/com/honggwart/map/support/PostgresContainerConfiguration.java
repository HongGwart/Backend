package com.honggwart.map.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * PostgreSQL 컨테이너만 정의한다.
 *
 * <p>ES와 분리해 둔 이유: 리포지토리 슬라이스 테스트({@code @DataJpaTest})는 ES가 전혀 필요 없는데
 * 한 설정에 묶어두면 슬라이스 테스트마다 ES 컨테이너까지 띄우게 된다. 슬라이스 테스트의
 * 존재 이유가 "필요한 것만 띄워 빠르게 검증한다"이므로 그 이점을 스스로 없애는 셈이 된다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainerConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        // Testcontainers 2.x의 PostgreSQLContainer는 self-type 제네릭이 없다(1.x의 <SELF>가 사라짐).
        return new PostgreSQLContainer(DockerImageName.parse("postgres:16"))
                .withDatabaseName("honggwart")
                .withUsername("honggwart")
                .withPassword("honggwart");
    }
}
