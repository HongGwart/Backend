package com.honggwart.map.domain.layer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;

public final class FloorPlanCornerDtos {
    private FloorPlanCornerDtos() {}

    @Schema(description = "EPSG:4326 경위도. 픽셀 좌표가 아닙니다.")
    public record Point(
            @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
            @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude) {}

    public record SaveRequest(
            @NotNull @PositiveOrZero Long expectedRevision,
            @NotNull UUID imageId,
            @Schema(description = "정확히 두 점. points[0]은 corner1, points[1]은 corner2이며 순서가 보존됩니다.")
            @NotNull @Size(min = 2, max = 2) List<@NotNull @Valid Point> points) {}

    public record Response(long layerId, long revision, UUID imageId, List<Point> points) {}
}
