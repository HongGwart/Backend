package com.honggwart.map.domain.search.application;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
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

    /** 인덱스별 문서 통계와 무관하게 같은 일치 단계에는 같은 점수를 부여한다. */
    private static final float EXACT_TOKEN_SCORE = 4.0f;
    private static final float BUILDING_PREFIX_SCORE = 3.0f;
    private static final float PREFIX_SCORE = 2.0f;
    private static final float MORPHOLOGY_SCORE = 1.0f;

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
        // Literal term/prefix queries must use the same normalization as indexed tokens.
        String text = query == null ? "" : Normalizer.normalize(query.trim().replaceAll(" +", " "),
                Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return List.of();
        }
        int size = Math.clamp(limit, 1, MAX_LIMIT);

        if (placesEnabled) {
            return autocompletePlacesAndUnmappedNodes(text, size);
        }
        SearchHits<NodeDocument> hits = elasticsearchOperations.search(
                searchQuery(text, size, "node_id", null), NodeDocument.class);

        // 노드당 도큐먼트가 하나라 중복은 구조적으로 생기지 않지만, 색인이 깨져 같은 노드가
        // 두 도큐먼트로 남는 경우에도 응답이 한 줄로 유지되도록 한 번 더 접는다(§5-4).
        LinkedHashSet<Long> seen = new LinkedHashSet<>();
        List<NodeSuggestionResponse> suggestions = new ArrayList<>();
        for (SearchHit<NodeDocument> hit : hits) {
            NodeDocument document = hit.getContent();
            if (document.getNodeId() == null || !seen.add(document.getNodeId())) {
                continue;
            }
            suggestions.add(nodeSuggestion(document));
        }
        return List.copyOf(suggestions);
    }

    private List<NodeSuggestionResponse> autocompletePlacesAndUnmappedNodes(String text, int size) {
        PlaceCatalog.SearchEligibility eligible = places.searchEligibility();
        // Apply eligibility inside Elasticsearch, before each top-N query. Filtering
        // after fetching would let mapped doors crowd out unreviewed search results.
        LinkedHashMap<Object, ScoredSuggestion> candidates = new LinkedHashMap<>();
        if (!eligible.placeIds().isEmpty()) {
            NativeQuery query = searchQuery(text, size, "place_id",
                    eligible.placeIds().stream().map(id -> FieldValue.of(id.toString())).toList());
            for (SearchHit<PlaceDocument> hit : elasticsearchOperations.search(query, PlaceDocument.class)) {
                PlaceDocument document = hit.getContent();
                UUID id = UUID.fromString(document.getPlaceId());
                candidates.putIfAbsent(id, new ScoredSuggestion(hit.getScore(),
                        new NodeSuggestionResponse(document.getNodeId(), document.getDisplayName(),
                                document.getNodeType(), document.getCategory(), id,
                                document.getPlaceKind(), document.getEntranceCount())));
            }
        }
        if (!eligible.unmappedNodeIds().isEmpty()) {
            NativeQuery query = searchQuery(text, size, "node_id",
                    eligible.unmappedNodeIds().stream().map(id -> FieldValue.of(id.longValue())).toList());
            for (SearchHit<NodeDocument> hit : elasticsearchOperations.search(query, NodeDocument.class)) {
                NodeDocument document = hit.getContent();
                candidates.putIfAbsent(document.getNodeId(),
                        new ScoredSuggestion(hit.getScore(), nodeSuggestion(document)));
            }
        }
        // Each source contributes at most N candidates; the final N is ranked
        // across both. Equal scores prefer a place, then stable UUID/node ID.
        return candidates.values().stream()
                .sorted(Comparator.comparingDouble(ScoredSuggestion::score).reversed()
                        .thenComparing(candidate -> candidate.suggestion().placeId() == null)
                        .thenComparing(candidate -> candidate.suggestion().placeId() == null
                                ? "" : candidate.suggestion().placeId().toString())
                        .thenComparingLong(candidate -> candidate.suggestion().nodeId()))
                .limit(size)
                .map(ScoredSuggestion::suggestion)
                .toList();
    }

    private record ScoredSuggestion(float score, NodeSuggestionResponse suggestion) {}

    private static NodeSuggestionResponse nodeSuggestion(NodeDocument document) {
        return new NodeSuggestionResponse(document.getNodeId(), document.getDisplayName(),
                document.getNodeType(), document.getCategory());
    }

    private NativeQuery searchQuery(String text, int size, String identityField, List<FieldValue> eligibleIds) {
        Query exact = Query.of(query -> query.term(term -> term.field("tokens").value(text)));
        Query prefix = Query.of(query -> query.prefix(term -> term.field("tokens").value(text)));
        boolean placeIndex = "place_id".equals(identityField);
        Query buildingPrefix = Query.of(query -> query.bool(bool -> bool
                .filter(prefix)
                .filter(filter -> filter.term(term -> term
                        .field(placeIndex ? "place_kind" : "node_type")
                        .value(placeIndex ? "BUILDING" : "SYMBOLIC")))));
        // Keep Nori matches as a fallback, including matches within a stored name.
        // AND prevents an unrelated candidate from matching just one query token.
        Query morphology = Query.of(query -> query.match(match -> match
                .field("ngram_tokens").query(text)
                .operator(co.elastic.clients.elasticsearch._types.query_dsl.Operator.And)));

        return NativeQuery.builder()
                .withQuery(builder -> builder.bool(bool -> bool
                        .filter(filter -> eligibleIds == null
                                ? filter.matchAll(all -> all)
                                : filter.terms(terms -> terms.field(identityField)
                                        .terms(values -> values.value(eligibleIds))))
                        // Only the strongest match counts. Room token repetition and
                        // differing node/place index statistics cannot reverse the tiers.
                        .must(must -> must.disMax(disMax -> disMax.tieBreaker(0.0).queries(
                                scored(exact, EXACT_TOKEN_SCORE),
                                scored(buildingPrefix, BUILDING_PREFIX_SCORE),
                                scored(prefix, PREFIX_SCORE),
                                scored(morphology, MORPHOLOGY_SCORE))))))
                .withPageable(PageRequest.of(0, size))
                .withSort(sort -> sort.score(score -> score.order(SortOrder.Desc)))
                .withSort(sort -> sort.field(field -> field.field(identityField).order(SortOrder.Asc)))
                .build();
    }

    private static Query scored(Query filter, float score) {
        return Query.of(query -> query.constantScore(constant -> constant.filter(filter).boost(score)));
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
