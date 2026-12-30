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

    /** Both owners of outbound endpoints and owners of inbound edges affect a workspace. */
    @Query("""
            select l.id, l.revision from MapLayer l where l.id <> :layerId and (
                exists (select e.id from Edge e where e.layer.id = :layerId
                    and (e.fromNode.layer.id = l.id or e.toNode.layer.id = l.id))
                or exists (select e.id from Edge e where e.layer.id = l.id
                    and (e.fromNode.layer.id = :layerId or e.toNode.layer.id = :layerId)))
            """)
    List<Object[]> findReferenceRevisions(Long layerId);
}
