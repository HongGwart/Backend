package com.honggwart.map.domain.layer.dao;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import com.honggwart.map.domain.layer.domain.OverlayImage;

public interface OverlayImageRepository extends JpaRepository<OverlayImage, UUID> {
    List<OverlayImage> findAllByLayerIdOrderByCreatedAtAsc(Long layerId);
    void deleteAllByLayerId(Long layerId);
}
