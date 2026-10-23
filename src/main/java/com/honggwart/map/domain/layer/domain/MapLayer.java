package com.honggwart.map.domain.layer.domain;

import com.honggwart.map.domain.common.model.BaseEntity;
import com.honggwart.map.domain.node.domain.Node;
import jakarta.persistence.*;
import lombok.*;
import java.util.LinkedHashMap;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "map_layer")
@Getter @Setter @Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id", callSuper = false)
public class MapLayer extends BaseEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private LayerKind kind = LayerKind.FLOOR_PLAN;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "building_node_id")
    private Node buildingNode;

    @Column(length = 20)
    private String floor;

    @Column(name = "floor_order", nullable = false)
    private int floorOrder;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "default_location", nullable = false, columnDefinition = "jsonb")
    @Builder.Default
    private Map<String,Object> defaultLocation = new LinkedHashMap<>();

    @Column(nullable = false)
    private long revision;
}
