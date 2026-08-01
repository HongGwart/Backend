package com.honggwart.map.helper;

import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import com.honggwart.map.config.PostgresContainerConfig;
import com.honggwart.map.global.config.JpaConfig;

/**
 * 리포지토리 슬라이스 테스트 공통 베이스.
 *
 * <p>{@code replace = NONE}이 핵심이다. {@code @DataJpaTest}는 기본적으로 데이터소스를 임베디드
 * DB로 갈아끼우는데, 그러면 Flyway 마이그레이션도 JSONB·{@code WITH RECURSIVE} 같은 PostgreSQL
 * 고유 기능도 검증되지 않는다. 실제 PostgreSQL 컨테이너를 그대로 쓴다.
 *
 * <p>ES는 띄우지 않는다({@link PostgresContainerConfig}만 import) — JPA 슬라이스에는
 * 불필요하고, 띄우면 슬라이스 테스트의 이점이 사라진다.
 *
 * <p>{@link JpaConfig}를 명시적으로 import하는 이유: {@code @DataJpaTest}는 main의
 * {@code @Configuration}을 스캔하지 않으므로 그대로 두면 {@code @EnableJpaAuditing}이 빠져
 * {@code BaseEntity}의 감사 필드가 null로 INSERT되고 NOT NULL 제약에 걸린다.
 *
 * <p>참고: Spring Boot 4는 테스트 슬라이스 애너테이션의 패키지를 기술별로 옮겼다.
 * {@code @DataJpaTest}는 {@code org.springframework.boot.data.jpa.test.autoconfigure},
 * {@code @AutoConfigureTestDatabase}는 {@code org.springframework.boot.jdbc.test.autoconfigure}에 있다
 * (3.x의 {@code ...test.autoconfigure.orm.jpa} / {@code ...test.autoconfigure.jdbc}가 아니다).
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PostgresContainerConfig.class, JpaConfig.class})
public abstract class RepositoryTest {
}
