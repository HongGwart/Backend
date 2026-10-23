package com.honggwart.map.domain.node.dto.request;

import java.util.Map;

import com.honggwart.map.domain.node.domain.NodeType;

import jakarta.validation.constraints.NotNull;

/**
 * 노드 생성·수정 요청 (API.md §3·§4).
 *
 * <p>POST와 PUT이 같은 본문을 쓴다 — 수정은 전체 교체(PUT 의미)라 생성과 필드 집합이 같다.
 *
 * <p>출입구 등록에 별도 엔드포인트는 없다 — {@code nodeType=ENTRANCE}이고 {@code parentNodeId}가
 * 건물을 가리키는 <b>일반 노드를 만들면 그것이 곧 출입구</b>다(API.md §3).
 * 대표 입구 지정은 {@code properties.isPrimary = true}로 한다.
 *
 * <p>Bean Validation을 여기에 건다. 컨트롤러의 {@code @Valid}가 실패하면
 * {@code GlobalExceptionHandler}가 400 + 공통 오류 형식으로 매핑한다.
 */
public record NodeCreateRequest(
        String name,
        @NotNull(message = "lat은 필수입니다") Double lat,
        @NotNull(message = "lng은 필수입니다") Double lng,
        Object floor,
        Integer floorOrder,
        Long parentNodeId,
        @NotNull(message = "nodeType은 필수입니다") NodeType nodeType,
        Boolean searchable,
        String roomNumber,
        Map<String, Object> properties
) {
    public String floorOrDefault() {
        return floor == null ? "0" : floor.toString().trim();
    }

    public int floorOrderOrDefault() {
        if (floorOrder != null) return floorOrder;
        try { return Integer.parseInt(floorOrDefault()); }
        catch (NumberFormatException ignored) { return 0; }
    }

    public boolean searchableOrDefault() {
        return Boolean.TRUE.equals(searchable);
    }
}
