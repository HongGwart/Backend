package com.honggwart.map.domain.facility;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import com.honggwart.map.domain.node.Node;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 편의시설·교외 상점의 <b>속성 전용</b> 테이블 (DATA_MODEL.md §2).
 *
 * <p>이름·좌표·층·검색 가능 여부는 전부 {@link Node}가 갖고 여기엔 카테고리와 부가 속성만 둔다.
 * 이렇게 해야 검색 단위가 노드 하나로 유지되어, 폐기한 Place/Node 이중 정체성이 되살아나지 않는다.
 * 방향도 Notion 기획서대로 facility → node이며 {@code node_id}는 NOT NULL이다.
 */
@Entity
@Table(name = "facility")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id")
public class Facility {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code Node → Facility} 역방향은 두지 않는다. 필요하면 {@link FacilityRepository}로 조회한다. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "node_id", nullable = false)
    private Node node;

    /**
     * 카테고리. <b>의도적으로 {@code String}이다.</b>
     *
     * <p>DATA_MODEL.md §2·§3이 값 집합을 미확정으로 남겼고(Figma의 9종은 "참고 후보일 뿐 확정이 아님"),
     * 컬럼도 {@code VARCHAR(32)}로 두라고 명시한다. 지금 Java enum으로 굳히면 확정되지 않은 값 집합이
     * 코드에 박혀 나중에 마이그레이션과 함께 뜯어내야 한다.
     * 값 집합이 확정되면 그때 enum으로 승격한다. → SPEC_ALIGNMENT.md §5-5
     */
    @Column(name = "category", nullable = false, length = 32)
    private String category;

    /** false면 주변상권(교외 상점). 그래프에 간선이 없어 라우팅 대상이 아니다(API.md §4). */
    @Column(name = "on_campus", nullable = false)
    private boolean onCampus;

    /** 운영시간·이미지·주소 등. 확정 전까지 여기 둔다(SPEC_ALIGNMENT.md §4-4·§4-5 — 구현 범위 밖). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "properties", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    private Map<String, Object> properties = new LinkedHashMap<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
