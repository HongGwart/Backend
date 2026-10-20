package com.honggwart.map.domain.search.dto.response;

import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;
/**
 * 자동완성 후보 한 줄 (API.md §1).
 *
 * @param category 해당 노드에 facility 행이 있을 때만 채워지고 없으면 null
 */
public record NodeSuggestionResponse(long nodeId, String displayName, String nodeType, String category,
                                     @Schema(types = {"string", "null"}, format = "uuid") UUID placeId,
                                     @Schema(types = {"string", "null"}) String placeKind,
                                     @Schema(types = {"integer", "null"}, minimum = "0") Integer entranceCount) {
    public NodeSuggestionResponse(long nodeId, String displayName, String nodeType, String category) {
        this(nodeId, displayName, nodeType, category, null, null, null);
    }
}
