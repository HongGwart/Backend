package com.honggwart.map.domain.search.dto.response;

import java.util.List;

/**
 * 노드 상세 (API.md §1 {@code GET /api/nodes/{nodeId}}).
 *
 * <p>데이터 원천은 <b>PostgreSQL</b>이다. ES는 검색용이고 상세 조회는 RDB가 진실의 원천이다
 * (SEARCH.md §5).
 */
public record NodeDetailResponse(
        long nodeId,
        String nodeType,
        String displayName,
        String floor,
        int floorOrder,
        String roomNumber,
        ParentSummary parent,
        List<EntranceSummary> entrances,
        FacilitySummary facility
) {

    /** 없으면 null. */
    public record ParentSummary(long nodeId, String displayName) {
    }

    /**
     * 자식 중 {@code node_type = ENTRANCE}인 노드.
     *
     * <p>{@code name}이 이전 계약의 {@code label}을, {@code isPrimary}가
     * {@code properties.isPrimary}를 대신한다(API.md §1).
     */
    public record EntranceSummary(long nodeId, String name, boolean isPrimary) {
    }

    /** 편의시설·교외 상점일 때만 채워진다. {@code onCampus=false}면 주변상권이다. */
    public record FacilitySummary(String category, boolean onCampus) {
    }
}
