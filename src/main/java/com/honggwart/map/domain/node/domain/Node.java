package com.honggwart.map.domain.node.domain;

import java.util.LinkedHashMap;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.honggwart.map.domain.common.model.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.util.UUID;
import com.honggwart.map.domain.layer.domain.MapLayer;

/**
 * 검색과 라우팅의 <b>단일 단위</b> (DATA_MODEL.md §1).
 *
 * <p>그래프의 점이자 사용자가 검색하는 대상이다. 이전 설계의 {@code Place}/{@code PlaceAlias}/
 * {@code PlaceEntrance} 3테이블은 폐기됐고, 포함 관계는 {@link #parentNode} 자기참조로,
 * 편의시설은 노드를 참조하는 속성 테이블({@code facility})로 표현한다.
 *
 * <p><b>이 엔티티에 indoor 여부는 없다.</b> 실내/실외는 지점이 아니라 구간의 성질이라
 * {@code Edge.isIndoor}가 단일 진실 원천이다(DATA_MODEL.md §2).
 */
@Entity
@Table(name = "node")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id", callSuper = false)
public class Node extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 검색 대상 노드의 정규명. WAYPOINT/JUNCTION/VERTICAL_LINK는 null이다. */
    @Column(name = "name", length = 200)
    private String name;

    /** "공학관 501호" 등 파생 표시명. {@link #deriveDisplayName()}이 유지한다. */
    @Column(name = "display_name", length = 200)
    private String displayName;

    @Column(name = "lat", nullable = false)
    private double lat;

    @Column(name = "lng", nullable = false)
    private double lng;

    /** 층 표시/식별 코드. 숫자뿐 아니라 B1, L 같은 캠퍼스 표기를 보존한다. */
    @Column(name = "floor", nullable = false, length = 20)
    private String floor;

    /** 라우팅 안내에서 위/아래 및 정렬을 판정하는 수치 순서. */
    @Column(name = "floor_order", nullable = false)
    private int floorOrder;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "layer_id")
    private MapLayer layer;

    @Column(name = "editor_id")
    private UUID editorId;

    /**
     * 상징 노드 포함 관계 (공학관 ⊃ 정문·T501…).
     *
     * <p><b>자기참조 단방향</b>이다. 자식 목록을 컬렉션으로 매핑하지 않는 이유는 상징 노드의
     * 자식이 수십~수백 개가 될 수 있어서다. 자식 조회는
     * {@link NodeRepository#findAllByParentNodeId(Long)}를 쓴다 (DATA_MODEL.md §3.2).
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_node_id")
    private Node parentNode;

    @Enumerated(EnumType.STRING)
    @Column(name = "node_type", nullable = false, length = 20)
    private NodeType nodeType;

    /**
     * ES 색인 대상 여부.
     *
     * <p>Notion의 "각 노드는 검색이 불가능한 노드일 수 있다"가 이 플래그다. 곡선 표현용
     * WAYPOINT·JUNCTION이 자동완성에 새어 나오지 않도록 <b>색인 경로 양쪽에서</b> 이 조건을
     * 건다(SEARCH.md §2).
     */
    @Column(name = "searchable", nullable = false)
    private boolean searchable;

    /** "501" 같은 호실 번호. 이 값이 있으면 강의실로 간주한다. */
    @Column(name = "room_number", length = 20)
    private String roomNumber;

    /** isPrimary/landmark/accessibility 등 동적 속성 (DATA_MODEL.md §3.2). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "properties", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    private Map<String, Object> properties = new LinkedHashMap<>();

    /**
     * {@code display_name} 파생 규칙 (DATA_MODEL.md §1).
     *
     * <p>{@code room_number}가 있으면 {@code "{parent.name} {room_number}호"}, 아니면 {@code name}과 같다.
     * 규칙이 이것뿐이므로 확장(§4-12)은 구현하지 않는다.
     *
     * <p>파생 컬럼이므로 저장·수정 시점에 항상 다시 계산한다. 호출자가 직접 넣은 값이 있어도
     * 규칙이 이긴다 — 그래야 "파생"이라는 말이 실제로 성립한다.
     */
    @PrePersist
    @PreUpdate
    void deriveDisplayName() {
        if (floor == null || floor.isBlank()) floor = "0";
        if (roomNumber != null && parentNode != null && parentNode.getName() != null) {
            this.displayName = parentNode.getName() + " " + roomNumber + "호";
        } else {
            this.displayName = name;
        }
    }

    /** 그래프에 적재 가능한가. SYMBOLIC은 지나갈 수 있는 지점이 아니다(ROUTING.md §3). */
    public boolean isTraversable() {
        return nodeType != NodeType.SYMBOLIC;
    }

    /** 이전 정수 기반 fixture/source 호환. */
    public static class NodeBuilder {
        private String floor;
        private int floorOrder;
        public NodeBuilder floor(String value) {
            this.floor = value;
            return this;
        }
        public NodeBuilder floor(int value) {
            this.floor = Integer.toString(value);
            this.floorOrder = value;
            return this;
        }
    }
}
