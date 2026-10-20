package com.honggwart.map.domain.placeinfo;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository.*;

import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.*;
import com.honggwart.map.global.exception.CustomException;
import java.util.*;
import org.junit.jupiter.api.Test;

class PlaceInfoServiceTest {
    private final PlaceInfoReadRepository repository = mock(PlaceInfoReadRepository.class);
    private final PlaceInfoService service = new PlaceInfoService(repository);

    @Test
    void batchLoadsAncestryOnceWithoutPerCardOrInventoryLookups() {
        List<Long> ids = new ArrayList<>();
        Map<Long, List<Ancestor>> chains = new HashMap<>();
        for (long id = 1; id <= 100; id++) {
            ids.add(id);
            chains.put(id, List.of(room(id, 101L), building(id)));
        }
        when(repository.ancestry(ids)).thenReturn(chains);
        assertThat(service.places(ids).items()).hasSize(100).allSatisfy(item -> {
            assertThat(item.kind()).isEqualTo(PlaceKind.ROOM);
            assertThat(item.introduction()).isEqualTo("건물 소개");
        });
        verify(repository).ancestry(ids);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void aFacilityWithNoIntroductionNeverFallsBackToItsBuilding() {
        Ancestor facility = new Ancestor(1, 0, false, 1, 101L, "POI", "PC실", "L", 1, "101",
                null, new FacilityData(20, "PC_ROOM", true, null, null));
        when(repository.ancestry(List.of(1L))).thenReturn(Map.of(1L, List.of(facility, building(1))));
        PlaceInfoResponse result = service.place(1);
        assertThat(result.kind()).isEqualTo(PlaceKind.FACILITY);
        assertThat(result.introduction()).isNull();
        assertThat(result.introductionSource()).isEqualTo(IntroductionSource.FACILITY);
        assertThat(result.introductionStatus()).isEqualTo(IntroductionStatus.MISSING);
        assertThat(result.building().nodeId()).isEqualTo(101);
    }

    @Test
    void sourceMappingConflictsDoNotPickOneOfSeveralAncestors() {
        Ancestor extra = new Ancestor(1, 2, false, 201, null, "SYMBOLIC", "R동", "0", 0, null,
                new BuildingData(201, "R", "홍문관", "다른 건물 소개", null, null, false), null);
        when(repository.ancestry(List.of(1L))).thenReturn(Map.of(1L, List.of(room(1, 101L), building(1), extra)));
        assertThat(service.place(1).introductionStatus()).isEqualTo(IntroductionStatus.UNRESOLVED);
        assertThat(service.place(1).introduction()).isNull();
    }

    @Test
    void validationRejectsMoreThan100RawIdsEvenIfAllAreDuplicates() {
        assertThatThrownBy(() -> service.places(Collections.nCopies(101, 1L))).isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> service.places(List.of(0L))).isInstanceOf(CustomException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void codeNormalizationOnlyAcceptsExplicitBuildingCodes() {
        assertThat(PlaceInfoService.normalizeCode(" t동 ")).isEqualTo("T");
        assertThat(PlaceInfoService.normalizeCode("mh")).isEqualTo("MH");
        assertThat(PlaceInfoService.normalizeCode("Z1동")).isEqualTo("Z1");
        assertThatThrownBy(() -> PlaceInfoService.normalizeCode("제4공학관")).isInstanceOf(CustomException.class);
    }

    private Ancestor room(long id, Long parent) {
        return new Ancestor(id, 0, false, id, parent, "POI", "T동 " + id + "호", "5", 5,
                Long.toString(id), null, null);
    }

    private Ancestor building(long requested) {
        return new Ancestor(requested, 1, false, 101, null, "SYMBOLIC", "T동", "0", 0, null,
                new BuildingData(101, "T", "제4공학관", "건물 소개", "정문(3층)", "05:00 - 23:00", false), null);
    }
}
