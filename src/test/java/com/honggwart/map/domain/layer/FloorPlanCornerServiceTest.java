package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.honggwart.map.domain.layer.application.FloorPlanCornerService;
import com.honggwart.map.domain.layer.dao.FloorPlanCornersRepository;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.layer.dao.OverlayImageRepository;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class FloorPlanCornerServiceTest {
    @ParameterizedTest
    @MethodSource("invalidPoints")
    void rejectsNonFiniteAndSignedZeroDuplicatesBeforeDatabaseAccess(List<Point> points) {
        MapLayerRepository layers = mock(MapLayerRepository.class);
        FloorPlanCornerService service = new FloorPlanCornerService(layers,
                mock(OverlayImageRepository.class), mock(FloorPlanCornersRepository.class));
        assertThatThrownBy(() -> service.save(1, new SaveRequest(0L, UUID.randomUUID(), points)))
                .isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        verifyNoInteractions(layers);
    }

    private static Stream<List<Point>> invalidPoints() {
        Point valid = new Point(126.9, 37.55);
        return Stream.of(
                List.of(new Point(Double.NaN, 37.0), valid),
                List.of(new Point(126.0, Double.POSITIVE_INFINITY), valid),
                List.of(new Point(Double.NEGATIVE_INFINITY, 37.0), valid),
                List.of(new Point(0.0, -0.0), new Point(-0.0, 0.0)));
    }
}
