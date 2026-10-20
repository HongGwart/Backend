package com.honggwart.map.domain.search.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.honggwart.map.domain.place.domain.PlaceView;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlaceTokenGeneratorTest {
    @Test
    void canonicalRoomKeepsLegacyBuildingRoomNotationsWithoutDoorMultiplicity() {
        PlaceView room = place(true, "ACTIVE");
        List<String> oneDoor = PlaceTokenGenerator.generate(room, List.of("전자공학과 사무실"), List.of("T", "T동", "공학관"));
        List<String> manyDoors = PlaceTokenGenerator.generate(room,
                List.of("전자공학과 사무실", "전자공학과 사무실", "T501", "t501"), List.of("T", "T동", "공학관"));
        assertThat(oneDoor).contains("t501", "t동 501", "공학관 501호", "501호", "전자공학과 사무실");
        assertThat(manyDoors).containsExactlyElementsOf(oneDoor);
    }

    @Test
    void canonicalVisibilityAndArchiveStateControlSearchability() {
        assertThat(PlaceTokenGenerator.generate(place(false, "ACTIVE"), List.of("visible door"), List.of())).isEmpty();
        assertThat(PlaceTokenGenerator.generate(place(true, "ARCHIVED"), List.of("visible door"), List.of())).isEmpty();
    }

    private PlaceView place(boolean searchable, String status) {
        return new PlaceView(UUID.randomUUID(), "ROOM", "공학관 501호", UUID.randomUUID(),
                "5", 5, "501", searchable, status, 101L, 0, List.of(), List.of("T501"));
    }
}
