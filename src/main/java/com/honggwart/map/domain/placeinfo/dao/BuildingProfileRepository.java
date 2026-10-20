package com.honggwart.map.domain.placeinfo.dao;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.honggwart.map.domain.placeinfo.domain.BuildingProfile;

public interface BuildingProfileRepository extends JpaRepository<BuildingProfile, Long> {
    Optional<BuildingProfile> findByBuildingCode(String buildingCode);
}
