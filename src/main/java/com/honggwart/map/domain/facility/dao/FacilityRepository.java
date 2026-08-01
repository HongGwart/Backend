package com.honggwart.map.domain.facility.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.honggwart.map.domain.facility.domain.Facility;

public interface FacilityRepository extends JpaRepository<Facility, Long> {

    /** 한 노드에 시설 행은 최대 하나라는 전제. 노드 상세·색인 시 카테고리를 채우는 데 쓴다. */
    Optional<Facility> findByNodeId(Long nodeId);

    List<Facility> findAllByNodeIdIn(List<Long> nodeIds);

    /** 주변상권(교외 상점) 목록. {@code false}면 그래프에 간선이 없어 라우팅 대상이 아니다. */
    List<Facility> findAllByOnCampus(boolean onCampus);
}
