package com.honggwart.map.domain.layer.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import com.honggwart.map.domain.common.model.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "overlay_image")
@Getter @Setter @Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id", callSuper = false)
public class OverlayImage extends BaseEntity {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layer_id", nullable = false)
    private MapLayer layer;
    @Column(nullable = false, length = 255) private String name;
    @Column(name = "content_type", nullable = false, length = 100) private String contentType;
    @Column(nullable = false) private byte[] content;
    @Column(name = "content_hash", nullable = false, length = 64) private String contentHash;
    @Column(name = "size_bytes", nullable = false) private long sizeBytes;
    @Column(nullable = false) private double opacity;
    @Column(nullable = false) private double scale;
    @Column(nullable = false) private double rotation;
    @Column(nullable = false) private double x;
    @Column(nullable = false) private double y;
    @Column(name = "natural_width", nullable = false) private int naturalWidth;
    @Column(name = "natural_height", nullable = false) private int naturalHeight;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    @Builder.Default private Map<String,Object> geo = new LinkedHashMap<>();
}
