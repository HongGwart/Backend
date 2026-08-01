package com.honggwart.map.domain.search.dto.response;

import java.util.List;

/** 응답 단위는 node_id다. searchable=true인 노드만 나온다(SEARCH.md §2). */
public record AutocompleteResponse(List<NodeSuggestionResponse> suggestions) {
}
