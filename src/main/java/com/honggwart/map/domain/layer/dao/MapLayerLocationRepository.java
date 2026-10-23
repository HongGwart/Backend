package com.honggwart.map.domain.layer.dao;

import com.honggwart.map.domain.layer.domain.MapLayerLocation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MapLayerLocationRepository extends JpaRepository<MapLayerLocation, Long> {
    List<MapLayerLocation> findAllByLayerIdOrderById(Long layerId);
    List<MapLayerLocation> findAllByBuildingNodeIdAndFloorIgnoreCase(Long buildingNodeId, String floor);
    void deleteAllByLayerId(Long layerId);
}
