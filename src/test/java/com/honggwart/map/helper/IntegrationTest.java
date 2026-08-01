package com.honggwart.map.helper;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import com.honggwart.map.config.TestcontainersConfig;

/**
 * PostgreSQL·Elasticsearch 컨테이너를 띄우는 통합 테스트 공통 베이스.
 *
 * <p>같은 컨텍스트 설정을 공유하는 테스트 클래스끼리는 Spring의 컨텍스트 캐시 덕에
 * 컨테이너가 재사용된다(클래스마다 새로 뜨지 않는다).
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
public abstract class IntegrationTest {
}
