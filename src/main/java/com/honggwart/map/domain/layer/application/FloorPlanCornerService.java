package com.honggwart.map.domain.layer.application;

import static com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.*;

import com.honggwart.map.domain.layer.dao.FloorPlanCornersRepository;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.layer.dao.OverlayImageRepository;
import com.honggwart.map.domain.layer.domain.FloorPlanCorners;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.layer.domain.OverlayImage;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FloorPlanCornerService {
    private final MapLayerRepository layers;
    private final OverlayImageRepository images;
    private final FloorPlanCornersRepository corners;
    @PersistenceContext private EntityManager entityManager;

    public FloorPlanCornerService(MapLayerRepository layers, OverlayImageRepository images,
                                  FloorPlanCornersRepository corners) {
        this.layers = layers; this.images = images; this.corners = corners;
    }

    // Both queries must observe the same revision even if another editor saves between them.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Response get(long layerId) {
        MapLayer layer = layers.findById(layerId)
                .orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
        requireFloorPlan(layer);
        return response(layer, corners.findById(layerId).orElse(null));
    }

    @Transactional
    public Response save(long layerId, SaveRequest request) {
        validate(request);
        MapLayer layer = layers.findLockedById(layerId)
                .orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
        entityManager.refresh(layer, LockModeType.PESSIMISTIC_WRITE);
        requireFloorPlan(layer);
        if (layer.getRevision() != request.expectedRevision()) {
            throw new CustomException(ErrorCode.LAYER_CONFLICT,
                    "expectedRevision=%d, currentRevision=%d".formatted(request.expectedRevision(), layer.getRevision()));
        }
        OverlayImage image = images.findById(request.imageId())
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_PARAMETER, "레이어에 없는 이미지입니다."));
        if (!image.getLayer().getId().equals(layerId)) invalid("레이어에 없는 이미지입니다.");

        FloorPlanCorners value = corners.findById(layerId)
                .orElseGet(() -> FloorPlanCorners.builder().layerId(layerId).build());
        Point first = request.points().get(0), second = request.points().get(1);
        value.setImage(image);
        value.setCorner1Longitude(first.longitude()); value.setCorner1Latitude(first.latitude());
        value.setCorner2Longitude(second.longitude()); value.setCorner2Latitude(second.latitude());
        corners.save(value);
        layer.setRevision(layer.getRevision() + 1);
        return response(layer, value);
    }

    private static Response response(MapLayer layer, FloorPlanCorners value) {
        return value == null ? new Response(layer.getId(), layer.getRevision(), null, List.of())
                : new Response(layer.getId(), layer.getRevision(), value.getImage().getId(), List.of(
                        new Point(value.getCorner1Longitude(), value.getCorner1Latitude()),
                        new Point(value.getCorner2Longitude(), value.getCorner2Latitude())));
    }

    private static void requireFloorPlan(MapLayer layer) {
        if (layer.getKind() != LayerKind.FLOOR_PLAN) invalid("평면도 레이어만 기준 꼭짓점을 지정할 수 있습니다.");
    }

    private static void validate(SaveRequest request) {
        if (request == null || request.expectedRevision() == null || request.expectedRevision() < 0
                || request.imageId() == null || request.points() == null || request.points().size() != 2) {
            invalid("expectedRevision, imageId와 정확히 두 개의 기준 꼭짓점이 필요합니다.");
        }
        for (Point point : request.points()) {
            if (point == null || point.longitude() == null || point.latitude() == null
                    || !Double.isFinite(point.longitude()) || !Double.isFinite(point.latitude())
                    || point.longitude() < -180 || point.longitude() > 180
                    || point.latitude() < -90 || point.latitude() > 90) {
                invalid("유한한 EPSG:4326 경위도가 필요합니다. 경도는 -180~180, 위도는 -90~90입니다.");
            }
        }
        Point first = request.points().get(0), second = request.points().get(1);
        if (first.longitude().doubleValue() == second.longitude().doubleValue()
                && first.latitude().doubleValue() == second.latitude().doubleValue()) {
            invalid("기준 꼭짓점 두 개는 서로 달라야 합니다.");
        }
    }

    private static void invalid(String message) {
        throw new CustomException(ErrorCode.INVALID_PARAMETER, message);
    }
}
