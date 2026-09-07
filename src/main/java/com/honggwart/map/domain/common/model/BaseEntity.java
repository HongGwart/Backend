package com.honggwart.map.domain.common.model;

import java.time.LocalDateTime;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;

/**
 * 모든 엔티티가 공유하는 감사 필드.
 *
 * <p>엔티티마다 {@code createdAt}/{@code updatedAt}을 따로 선언하면 어떤 테이블에 시각이 있고
 * 없는지가 엔티티를 열어봐야만 알 수 있다. 여기에 모아 네 테이블이 같은 규칙을 따르게 한다.
 *
 * <p>값을 채우는 주체는 Hibernate가 아니라 Spring Data JPA Auditing이다 —
 * {@code global/config/JpaConfig}의 {@code @EnableJpaAuditing}이 컨텍스트에 있어야 동작한다.
 *
 * <p>gdsc-server의 {@code BaseEntity}가 갖는 {@code createdBy}/{@code updatedBy}와
 * {@code AbstractAggregateRoot} 상속은 두지 않는다. 전자는 기록할 사용자가 없고(인증 비대상),
 * 후자는 본 프로젝트가 엔티티가 아니라 서비스에서 {@code ApplicationEventPublisher}로
 * 이벤트를 발행하므로 쓰이지 않는다.
 */
@Getter
@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
public abstract class BaseEntity {

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
