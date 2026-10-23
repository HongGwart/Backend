package com.honggwart.map.domain.search.dto.response;

import java.util.List;

/** 장소 기능 활성화 시 searchable=true인 활성 장소당 한 항목이다. */
public record AutocompleteResponse(List<NodeSuggestionResponse> suggestions) {
}
