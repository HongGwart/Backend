package com.honggwart.map.domain.layer.dao;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import com.honggwart.map.domain.layer.domain.MapLayer;
import jakarta.persistence.LockModeType;

public interface MapLayerRepository extends JpaRepository<MapLayer, Long> {
    List<MapLayer> findAllByOrderByNameAsc();
    Optional<MapLayer> findByNameIgnoreCase(String name);
    boolean existsByBuildingNodeIdAndFloorIgnoreCase(Long buildingId, String floor);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from MapLayer l where l.id = :id")
    Optional<MapLayer> findLockedById(Long id);
}
