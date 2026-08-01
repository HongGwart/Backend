package com.honggwart.map.admin.api.dto;

import java.util.Map;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 관리자 API 요청 본문 (API.md §3·§4).
 *
 * <p>Bean Validation을 여기에 건다. 컨트롤러의 {@code @Valid}가 실패하면
 * {@code ApiExceptionHandler}가 400 + 공통 오류 형식으로 매핑한다.
 */
public final class AdminRequests {

    private AdminRequests() {
    }

    /**
     * 노드 생성·수정.
     *
     * <p>출입구 등록에 별도 엔드포인트는 없다 — {@code nodeType=ENTRANCE}이고 {@code parentNodeId}가
     * 건물을 가리키는 <b>일반 노드를 만들면 그것이 곧 출입구</b>다(API.md §3).
     * 대표 입구 지정은 {@code properties.isPrimary = true}로 한다.
     */
    public record NodeRequest(
            String name,
            @NotNull(message = "lat은 필수입니다") Double lat,
            @NotNull(message = "lng은 필수입니다") Double lng,
            Integer floor,
            Long parentNodeId,
            @NotNull(message = "nodeType은 필수입니다") NodeType nodeType,
            Boolean searchable,
            String roomNumber,
            Map<String, Object> properties
    ) {
        public int floorOrDefault() {
            return floor == null ? 0 : floor;
        }

        public boolean searchableOrDefault() {
            return Boolean.TRUE.equals(searchable);
        }
    }

    public record AliasRequest(
            @NotBlank(message = "alias는 비어 있을 수 없습니다") String alias
    ) {
    }

    public record EdgeRequest(
            @NotNull(message = "fromNodeId는 필수입니다") Long fromNodeId,
            @NotNull(message = "toNodeId는 필수입니다") Long toNodeId,
            @NotNull(message = "weight는 필수입니다")
            @Positive(message = "weight는 0보다 커야 합니다") Double weight,
            @NotNull(message = "edgeType은 필수입니다") EdgeType edgeType,
            @NotNull(message = "isIndoor는 필수입니다") Boolean isIndoor,
            Boolean bidirectional,
            Map<String, Object> properties
    ) {
        public boolean bidirectionalOrDefault() {
            return bidirectional == null || bidirectional;
        }
    }

    /** {@code nodeId}는 필수다. 이름·좌표·검색 가능 여부는 노드 쪽에서 설정한다(DATA_MODEL.md §2). */
    public record FacilityRequest(
            @NotNull(message = "nodeId는 필수입니다") Long nodeId,
            @NotBlank(message = "category는 비어 있을 수 없습니다") String category,
            Boolean onCampus,
            Map<String, Object> properties
    ) {
        public boolean onCampusOrDefault() {
            return onCampus == null || onCampus;
        }
    }
}
