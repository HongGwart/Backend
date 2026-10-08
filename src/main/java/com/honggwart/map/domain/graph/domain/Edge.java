package com.honggwart.map.domain.graph.domain;

import java.util.LinkedHashMap;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.honggwart.map.domain.common.model.BaseEntity;
import com.honggwart.map.domain.node.domain.Node;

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
 * 캠퍼스 그래프의 간선 (DATA_MODEL.md §2).
 *
 * <p><b>실내/실외 판정의 단일 진실 원천이 이 엔티티의 {@link #indoor}다.</b> 실내인지 야외인지는
 * 지점이 아니라 구간의 성질이라 노드가 아닌 간선이 가진다 — 출입문처럼 경계에 놓인 지점은
 * 실내라고도 실외라고도 할 수 없어 노드 플래그로는 표현 자체가 되지 않는다.
 * ROUTING.md §5의 진입·이탈 step, 실내 회전 억제, {@code polyline[].indoor}가 모두 이 값에 의존한다.
 */
@Entity
@Table(name = "edge")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id", callSuper = false)
public class Edge extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "from_node_id", nullable = false)
    private Node fromNode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "to_node_id", nullable = false)
    private Node toNode;

    /** 보행 거리 또는 엘리베이터 환산 비용. 모드별 배수는 {@code WeightPolicy}가 적용하며 이 값 자체는 불변이다. */
    @Column(name = "weight", nullable = false)
    private double weight;

    @Enumerated(EnumType.STRING)
    @Column(name = "weight_mode", nullable = false, length = 10)
    @Builder.Default
    private WeightMode weightMode = WeightMode.MANUAL;

    @Enumerated(EnumType.STRING)
    @Column(name = "edge_type", nullable = false, length = 20)
    private EdgeType edgeType;

    /**
     * 이 구간이 실내인지. {@link EdgeType}과 <b>직교</b>한다 — 옥외 계단({@code STAIR} + 실외),
     * 건물 사이 실외 통로가 실제로 존재하므로 타입에서 추론하면 안 된다.
     */
    @Column(name = "is_indoor", nullable = false)
    private boolean indoor;

    @Column(name = "bidirectional", nullable = false)
    private boolean bidirectional;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "layer_id")
    private MapLayer layer;

    @Column(name = "editor_id")
    private UUID editorId;

    @Column(name = "editor_feature_id")
    private UUID editorFeatureId;

    @Column(name = "editor_segment_index")
    private Integer editorSegmentIndex;

    /** roadName/corridorName/crosswalk 등. transport는 {@link #edgeType}에서 도출하므로 여기 두지 않는다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "properties", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    private Map<String, Object> properties = new LinkedHashMap<>();

    /** 층을 이동하는 간선인가. FLOOR_CHANGE step은 이 조건에서만 생성된다(V2__seed.sql §0-2). */
    public boolean isVerticalTransport() {
        return edgeType == EdgeType.STAIR || edgeType == EdgeType.ELEVATOR;
    }
}
