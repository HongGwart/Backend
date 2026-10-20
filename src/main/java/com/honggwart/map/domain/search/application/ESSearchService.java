package com.honggwart.map.domain.search.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.search.dto.response.NodeDetailResponse;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.domain.search.domain.NodeDocument;
import com.honggwart.map.domain.search.domain.PlaceDocument;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.domain.PlaceMember;
import com.honggwart.map.domain.place.domain.PlaceView;

/**
 * Elasticsearch 기반 자동완성 구현 (SEARCH.md §5).
 */
@Service
public class ESSearchService implements SearchService {

    /** API.md §1 — limit 상한. */
    private static final int MAX_LIMIT = 50;

    /** 완전 일치 토큰에 주는 가산점. prefix 조각보다 정확한 표기를 위로 올린다. */
    private static final float EXACT_TOKEN_BOOST = 3.0f;

    private final ElasticsearchOperations elasticsearchOperations;
    private final NodeRepository nodeRepository;
    private final FacilityRepository facilityRepository;
    private final PlaceCatalog places;
    private final boolean placesEnabled;

    public ESSearchService(ElasticsearchOperations elasticsearchOperations,
                           NodeRepository nodeRepository,
                           FacilityRepository facilityRepository,
                           PlaceCatalog places,
                           @Value("${app.places.enabled:false}") boolean placesEnabled) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.nodeRepository = nodeRepository;
        this.facilityRepository = facilityRepository;
        this.places = places;
        this.placesEnabled = placesEnabled;
    }

    @Override
    public List<NodeSuggestionResponse> autocomplete(String query, int limit) {
        // 정규화(NFC·소문자·공백 단일화)는 §2의 char_filter와 lowercase 필터가 색인·질의에 동일하게
        // 적용하므로 클라이언트 측은 trim만 한다.
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            return List.of();
        }
        int size = Math.clamp(limit, 1, MAX_LIMIT);

        var queryBuilder = NativeQuery.builder()
                .withQuery(builder -> builder.bool(bool -> bool
                        // ngram_tokens는 색인 시점에 edge_ngram이 걸려 있어 평범한 match가 곧 prefix 매칭이다.
                        // 질의에까지 ngram을 적용하면 매칭이 어긋난다(§2 "edge_ngram은 색인 전용").
                        //
                        // operator=AND인 이유: 기본값 OR이면 질의 토큰 중 하나만 걸려도 히트라
                        // '임시별칭'이 '임시색인검증노드'를 끌어온다(둘 다 '임시'를 포함). 자동완성에서
                        // 이 느슨함은 무관한 후보를 섞어 넣는다. §5가 제안하는 bool_prefix도
                        // "마지막 항만 prefix, 나머지는 모두 일치"라 AND 쪽에 가깝다.
                        .should(should -> should.match(match -> match
                                .field("ngram_tokens")
                                .query(text)
                                .operator(co.elastic.clients.elasticsearch._types.query_dsl.Operator.And)))
                        .should(should -> should.match(match -> match
                                .field("tokens")
                                .query(text)
                                .boost(EXACT_TOKEN_BOOST)))
                        .minimumShouldMatch("1")))
                .withPageable(PageRequest.of(0, size));
        if (placesEnabled) {
            queryBuilder.withSort(sort -> sort.score(score -> score.order(co.elastic.clients.elasticsearch._types.SortOrder.Desc)))
                    .withSort(sort -> sort.field(field -> field.field("place_id")
                            .order(co.elastic.clients.elasticsearch._types.SortOrder.Asc)));
            return elasticsearchOperations.search(queryBuilder.build(), PlaceDocument.class).stream()
                    .map(hit -> hit.getContent())
                    .map(document -> new NodeSuggestionResponse(document.getNodeId(), document.getDisplayName(),
                            document.getNodeType(), document.getCategory(), UUID.fromString(document.getPlaceId()),
                            document.getPlaceKind(), document.getEntranceCount()))
                    .toList();
        }
        NativeQuery nativeQuery = queryBuilder.build();

        SearchHits<NodeDocument> hits = elasticsearchOperations.search(nativeQuery, NodeDocument.class);

        // 노드당 도큐먼트가 하나라 중복은 구조적으로 생기지 않지만, 색인이 깨져 같은 노드가
        // 두 도큐먼트로 남는 경우에도 응답이 한 줄로 유지되도록 한 번 더 접는다(§5-4).
        LinkedHashSet<Long> seen = new LinkedHashSet<>();
        List<NodeSuggestionResponse> suggestions = new ArrayList<>();
        for (SearchHit<NodeDocument> hit : hits) {
            NodeDocument document = hit.getContent();
            if (document.getNodeId() == null || !seen.add(document.getNodeId())) {
                continue;
            }
            suggestions.add(new NodeSuggestionResponse(
                    document.getNodeId(),
                    document.getDisplayName(),
                    document.getNodeType(),
                    document.getCategory()));
        }
        return List.copyOf(suggestions);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<NodeDetailResponse> findById(long nodeId) {
        return nodeRepository.findById(nodeId).map(this::toDetail);
    }

    private NodeDetailResponse toDetail(Node node) {
        PlaceView place = placesEnabled ? places.forNode(node.getId()).orElse(null) : null;
        Node parent = node.getParentNode();
        NodeDetailResponse.ParentSummary parentSummary = parent == null
                ? null
                : new NodeDetailResponse.ParentSummary(parent.getId(), parent.getDisplayName());

        List<NodeDetailResponse.EntranceSummary> entrances = place != null
                ? place.members().stream().filter(PlaceMember::access)
                    .map(member -> new NodeDetailResponse.EntranceSummary(member.nodeId(), member.name(),
                            member.primary(), member.role(), member.lat(), member.lng(), member.floor(), member.floorOrder()))
                    .toList()
                : nodeRepository
                .findAllByParentNodeIdAndNodeType(node.getId(), NodeType.ENTRANCE).stream()
                .map(entrance -> new NodeDetailResponse.EntranceSummary(
                        entrance.getId(),
                        entrance.getName(),
                        Boolean.TRUE.equals(entrance.getProperties().get("isPrimary"))))
                .toList();

        NodeDetailResponse.FacilitySummary facility = facilityRepository.findByNodeId(node.getId())
                .map(row -> new NodeDetailResponse.FacilitySummary(row.getCategory(), row.isOnCampus()))
                .orElse(null);
        if (place != null) facility = places.facility(place.id())
                .map(content -> new NodeDetailResponse.FacilitySummary(content.category(), content.onCampus()))
                .orElse(facility);

        return new NodeDetailResponse(
                node.getId(),
                node.getNodeType().name(),
                node.getDisplayName(),
                node.getFloor(),
                node.getFloorOrder(),
                node.getRoomNumber(),
                parentSummary,
                entrances,
                facility,
                place == null ? null : place.id());
    }

    /** 색인 시 카테고리를 채우기 위한 조회 — {@code NodeIndexer}가 쓴다. */
    Optional<Facility> facilityOf(long nodeId) {
        return facilityRepository.findByNodeId(nodeId);
    }
}
