package com.honggwart.map.domain.layer.dao;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import com.honggwart.map.domain.layer.domain.OverlayImage;

public interface OverlayImageRepository extends JpaRepository<OverlayImage, UUID> {
    List<OverlayImage> findAllByLayerIdOrderByCreatedAtAsc(Long layerId);

    /** Explicit scalar projection: polling must never hydrate the original image bytes. */
    @Query("""
            select i.id as id, i.name as name, i.contentType as contentType,
                   i.sizeBytes as sizeBytes, i.contentHash as contentHash,
                   i.opacity as opacity, i.scale as scale, i.rotation as rotation,
                   i.x as x, i.y as y, i.naturalWidth as naturalWidth,
                   i.naturalHeight as naturalHeight, i.geo as geo
              from OverlayImage i where i.layer.id = :layerId order by i.createdAt asc
            """)
    List<Metadata> findMetadataByLayerId(Long layerId);

    /** Transform edits do not read, dirty-check, or rewrite the immutable bytea column. */
    @Modifying(flushAutomatically = true)
    @Query("""
            update OverlayImage i set i.opacity = :opacity, i.scale = :scale,
                   i.rotation = :rotation, i.x = :x, i.y = :y,
                   i.naturalWidth = :width, i.naturalHeight = :height, i.geo = :geo,
                   i.updatedAt = local datetime
             where i.layer.id = :layerId and i.id = :imageId
            """)
    int updateTransform(Long layerId, UUID imageId, double opacity, double scale,
                        double rotation, double x, double y, int width, int height, Map<String,Object> geo);

    @Modifying(flushAutomatically = true)
    @Query("delete from OverlayImage i where i.layer.id = :layerId")
    void deleteAllByLayerId(Long layerId);

    interface Metadata {
        UUID getId();
        String getName();
        String getContentType();
        long getSizeBytes();
        String getContentHash();
        double getOpacity();
        double getScale();
        double getRotation();
        double getX();
        double getY();
        int getNaturalWidth();
        int getNaturalHeight();
        Map<String,Object> getGeo();
    }
}
