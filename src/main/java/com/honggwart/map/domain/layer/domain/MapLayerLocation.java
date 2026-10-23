package com.honggwart.map.domain.layer.domain;

import com.honggwart.map.domain.node.domain.Node;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "map_layer_location", uniqueConstraints = @UniqueConstraint(columnNames = {"layer_id", "building_node_id", "floor"}))
@Getter @Setter @Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MapLayerLocation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layer_id", nullable = false)
    private MapLayer layer;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "building_node_id", nullable = false)
    private Node buildingNode;
    @Column(nullable = false, length = 20)
    private String floor;
    @Column(name = "floor_order", nullable = false)
    private int floorOrder;
}
