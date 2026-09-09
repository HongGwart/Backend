package com.honggwart.map.domain.layer.domain;

import com.honggwart.map.domain.common.model.BaseEntity;
import com.honggwart.map.domain.node.domain.Node;
import jakarta.persistence.*;
import lombok.*;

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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "building_node_id", nullable = false)
    private Node buildingNode;

    @Column(nullable = false, length = 20)
    private String floor;

    @Column(name = "floor_order", nullable = false)
    private int floorOrder;

    @Column(nullable = false)
    private long revision;
}
