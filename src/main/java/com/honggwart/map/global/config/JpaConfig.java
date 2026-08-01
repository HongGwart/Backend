package com.honggwart.map.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * JPA Auditing 활성화 — {@code BaseEntity}의 {@code @CreatedDate}·{@code @LastModifiedDate}가
 * 값을 채우려면 이 설정이 컨텍스트에 있어야 한다.
 *
 * <p>gdsc-server는 여기에 {@code AuditorAware}를 함께 등록해 {@code createdBy}·{@code updatedBy}를
 * 채우지만, 본 프로젝트는 사용자 인증이 없어(ARCHITECTURE.md §1) 기록할 주체가 없다. 그래서
 * 시각 두 개만 감사한다.
 *
 * <p><b>주의.</b> {@code @DataJpaTest} 슬라이스는 main의 {@code @Configuration}을 스캔하지 않는다.
 * 슬라이스 테스트에서 감사 필드가 null로 INSERT되지 않도록 테스트 베이스가 이 클래스를
 * 명시적으로 import한다.
 */
@Configuration
@EnableJpaAuditing
public class JpaConfig {
}
