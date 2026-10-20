package com.honggwart.map.domain.placeinfo.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.honggwart.map.domain.placeinfo.domain.FacilityProfile;

public interface FacilityProfileRepository extends JpaRepository<FacilityProfile, Long> {
    List<FacilityProfile> findAllBySourceRecordKey(String sourceRecordKey);
}
