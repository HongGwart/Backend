package com.honggwart.map.domain.facility.api;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.common.dto.IdResponse;
import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dto.request.FacilityCreateRequest;

import jakarta.validation.Valid;

/**
 * 시설 관리자 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b>
 */
@RestController
@RequestMapping("/api/admin/facilities")
public class AdminFacilityController {

    private final AdminFacilityService adminFacilityService;

    public AdminFacilityController(AdminFacilityService adminFacilityService) {
        this.adminFacilityService = adminFacilityService;
    }

    @PostMapping
    public ResponseEntity<IdResponse> createFacility(
            @Valid @RequestBody FacilityCreateRequest request) {
        Facility saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/facilities/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/{id}")
    public IdResponse updateFacility(@PathVariable("id") long id,
                                     @Valid @RequestBody FacilityCreateRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteFacility(@PathVariable("id") long id) {
        adminFacilityService.deleteFacility(id);
        return ResponseEntity.noContent().build();
    }

    private Facility save(Long id, FacilityCreateRequest request) {
        return adminFacilityService.saveFacility(
                id, request.nodeId(), request.category(),
                request.onCampusOrDefault(), request.properties());
    }
}
