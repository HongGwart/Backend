package com.honggwart.map.domain.layer.domain;

import com.honggwart.map.domain.common.model.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

/** Ordered geographic reference points, independent of editable routing features. */
@Entity
@Table(name = "floor_plan_corners")
@Getter @Setter @Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FloorPlanCorners extends BaseEntity {
    @Id
    @Column(name = "layer_id")
    private Long layerId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "image_id", nullable = false)
    private OverlayImage image;

    @Column(name = "corner1_longitude", nullable = false)
    private double corner1Longitude;
    @Column(name = "corner1_latitude", nullable = false)
    private double corner1Latitude;
    @Column(name = "corner2_longitude", nullable = false)
    private double corner2Longitude;
    @Column(name = "corner2_latitude", nullable = false)
    private double corner2Latitude;
}
