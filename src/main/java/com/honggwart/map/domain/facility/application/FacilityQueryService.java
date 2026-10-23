package com.honggwart.map.domain.facility.application;

import com.honggwart.map.domain.facility.dao.FacilityListRepository;
import com.honggwart.map.domain.facility.dto.response.FacilityListResponse;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class FacilityQueryService {
    private final FacilityListRepository facilities;

    public FacilityQueryService(FacilityListRepository facilities) {
        this.facilities = facilities;
    }

    public FacilityListResponse list(String category) {
        String normalized = category == null ? null : category.strip();
        if (normalized != null && (normalized.isEmpty() || normalized.length() > 32)) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER, "category는 공백을 제외한 1~32자여야 합니다.");
        }
        return new FacilityListResponse(facilities.findAll(normalized));
    }
}
