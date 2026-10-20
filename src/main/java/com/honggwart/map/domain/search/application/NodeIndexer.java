package com.honggwart.map.domain.search.application;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.node.dao.NodeAliasRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.event.NodeDeletedEvent;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.search.dao.NodeSearchRepository;
import com.honggwart.map.domain.search.domain.NodeDocument;
import com.honggwart.map.domain.search.domain.TokenGenerator;

/**
 * ES 색인 동기화 (SEARCH.md §4·§6).
 *
 * <p>전략은 <b>트랜잭션 커밋 후 동기 색인</b>이다. 변경 트랜잭션이 커밋되면 이벤트가 도착하고,
 * 이 컴포넌트가 노드·별칭·부모·시설을 다시 읽어 도큐먼트를 upsert한다.
 */
@Component
public class NodeIndexer {

    private static final Logger log = LoggerFactory.getLogger(NodeIndexer.class);

    /** 1차에는 노드별 가중치를 튜닝하지 않는다. 순위는 ES 점수가 결정한다. */
    private static final float DEFAULT_WEIGHT = 1.0f;

    private final NodeRepository nodeRepository;
    private final NodeAliasRepository nodeAliasRepository;
    private final FacilityRepository facilityRepository;
    private final NodeSearchRepository nodeSearchRepository;
    private final ElasticsearchOperations elasticsearchOperations;
    private final PlaceIndexSync placeIndex;
    private final boolean placesEnabled;

    public NodeIndexer(NodeRepository nodeRepository,
                       NodeAliasRepository nodeAliasRepository,
                       FacilityRepository facilityRepository,
                       NodeSearchRepository nodeSearchRepository,
                       ElasticsearchOperations elasticsearchOperations,
                       PlaceIndexSync placeIndex,
                       @Value("${app.places.enabled:false}") boolean placesEnabled) {
        this.nodeRepository = nodeRepository;
        this.nodeAliasRepository = nodeAliasRepository;
        this.facilityRepository = facilityRepository;
        this.nodeSearchRepository = nodeSearchRepository;
        this.elasticsearchOperations = elasticsearchOperations;
        this.placeIndex = placeIndex;
        this.placesEnabled = placesEnabled;
    }

    /**
     * 커밋 후 동기 색인 (SEARCH.md §4).
     *
     * <p><b>AFTER_COMMIT인 이유</b>: 커밋 전에 색인하면 트랜잭션이 롤백됐을 때 ES에만 존재하는
     * 유령 문서가 남는다. RDB를 진실의 원천으로 두는 이상 색인은 커밋이 확정된 뒤여야 한다.
     *
     * <p><b>REQUIRES_NEW인 이유</b>: 이 시점의 원래 트랜잭션은 이미 커밋돼 재사용할 수 없다.
     * 새 트랜잭션을 열지 않으면 노드·별칭 조회가 실패한다.
     *
     * <p>실패는 로그만 남긴다(§4-7). 색인 실패로 이미 커밋된 사용자 변경을 되돌릴 수는 없고,
     * 재색인으로 복구할 수 있기 때문이다. 알림·재시도는 1차 범위 밖이다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void onNodePersisted(NodePersistedEvent event) {
        try {
            index(event.nodeId());
        } catch (Exception exception) {
            log.error("색인 실패: nodeId={}. 전체 재색인으로 복구할 수 있습니다.", event.nodeId(), exception);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNodeDeleted(NodeDeletedEvent event) {
        // PlaceChangedEvent updates the former logical owner. The legacy node
        // document must also disappear while place search is enabled.
        try {
            delete(event.nodeId());
        } catch (Exception exception) {
            log.error("색인 삭제 실패: nodeId={}", event.nodeId(), exception);
        }
    }

    /**
     * 두 검색 경로를 동기화한다. 활성화 시 반환값은 장소 문서 수이며,
     * 비활성화 시 노드 문서 수다. 노드 인덱스는 두 모드 모두 갱신한다.
     *
     * <p>비용이 크므로 운영용이다. 노드별로 조회하면 노드 수만큼 쿼리가 나가므로
     * 별칭·시설을 한 번에 읽어 메모리에서 묶는다.
     */
    @Transactional(readOnly = true)
    public int reindexAll() {
        int nodeCount = reindexLegacyNodes();
        return placesEnabled ? placeIndex.rebuild() : nodeCount;
    }

    /** Legacy documents preserve unreviewed search results and flag rollback. */
    @Transactional(readOnly = true)
    public int reindexLegacyNodes() {
        // 색인 대상 조건은 여기에도 반드시 건다(SEARCH.md §2 — 색인 경로 양쪽 모두).
        List<Node> targets = nodeRepository.findAllBySearchableTrue();
        if (targets.isEmpty()) {
            nodeSearchRepository.deleteAll();
            refresh();
            return 0;
        }

        Map<Long, List<NodeAlias>> aliasesByNode = aliasesFor(targets);
        Map<Long, Facility> facilityByNode = facilitiesFor(targets);
        Map<Long, List<NodeAlias>> parentAliases = parentAliasesFor(targets);

        List<NodeDocument> documents = targets.stream()
                .map(node -> toDocument(node, aliasesByNode, parentAliases, facilityByNode))
                .filter(document -> !document.getTokens().isEmpty())
                .toList();

        nodeSearchRepository.deleteAll();
        nodeSearchRepository.saveAll(documents);
        refresh();
        log.info("전체 재색인 완료: {}건", documents.size());
        return documents.size();
    }

    /** 단건 색인. {@code searchable=false}이거나 토큰이 없으면 색인 대신 삭제한다. */
    @Transactional(readOnly = true)
    public void index(long nodeId) {
        try {
            indexLegacyNodeAndChildren(nodeId);
        } finally {
            // One index failure must not suppress synchronization of the other.
            if (placesEnabled) placeIndex.nodeChanged(nodeId);
        }
    }

    private void indexLegacyNodeAndChildren(long nodeId) {
        Node node = nodeRepository.findById(nodeId).orElse(null);
        // A parent name/alias participates in its direct children's room tokens.
        // Include unreviewed children even when the parent already has a place.
        List<Node> targets = new ArrayList<>(nodeRepository.findAllByParentNodeId(nodeId));
        if (node != null) targets.add(node);
        else nodeSearchRepository.deleteById(String.valueOf(nodeId));
        if (!targets.isEmpty()) {
            Map<Long, List<NodeAlias>> aliases = aliasesFor(targets);
            Map<Long, List<NodeAlias>> parentAliases = parentAliasesFor(targets);
            Map<Long, Facility> facilities = facilitiesFor(targets);
            List<NodeDocument> documents = new ArrayList<>();
            for (Node target : targets) {
                NodeDocument document = toDocument(target, aliases, parentAliases, facilities);
                if (document.getTokens().isEmpty()) {
                    nodeSearchRepository.deleteById(String.valueOf(target.getId()));
                } else {
                    documents.add(document);
                }
            }
            if (!documents.isEmpty()) nodeSearchRepository.saveAll(documents);
        }
        refresh();
    }

    public void delete(long nodeId) {
        nodeSearchRepository.deleteById(String.valueOf(nodeId));
        refresh();
    }

    /**
     * 색인 직후 검색 가능하도록 강제 refresh한다.
     *
     * <p>ES는 기본 1초 주기로만 refresh하므로 이것이 없으면 "저장했는데 검색되지 않는" 구간이
     * 생긴다. SEARCH.md §4가 동기 색인을 택한 이유(호출자가 결과를 기다림)와 검증 항목
     * "커밋 → 즉시 검색 가능"을 만족시키려면 필요하다.
     *
     * <p>비용: 관리자 편집은 드문 작업이라 편집당 refresh는 감당할 만하다. 대량 변경은
     * {@link #reindexAll()}이 한 번만 refresh하도록 따로 처리한다.
     */
    private void refresh() {
        elasticsearchOperations.indexOps(NodeDocument.class).refresh();
    }

    private NodeDocument toDocument(Node node,
                                    Map<Long, List<NodeAlias>> aliasesByNode,
                                    Map<Long, List<NodeAlias>> parentAliasesByNode,
                                    Map<Long, Facility> facilityByNode) {
        Node parent = node.getParentNode();
        List<String> tokens = TokenGenerator.generate(
                node,
                aliasesByNode.getOrDefault(node.getId(), List.of()),
                parent,
                parentAliasesByNode.getOrDefault(node.getId(), List.of()));

        Facility facility = facilityByNode.get(node.getId());
        return NodeDocument.builder()
                .id(String.valueOf(node.getId()))
                .nodeId(node.getId())
                .nodeType(node.getNodeType().name())
                .displayName(node.getDisplayName())
                .tokens(tokens)
                // 같은 토큰 집합을 두 필드에 넣는다. keyword(정확 매칭)와 edge_ngram(prefix)은
                // 매칭 방식이 다를 뿐 대상은 동일한 표기 목록이기 때문이다(§2).
                .ngramTokens(tokens)
                .category(facility == null ? null : facility.getCategory())
                .weight(DEFAULT_WEIGHT)
                .build();
    }

    private Map<Long, List<NodeAlias>> aliasesFor(List<Node> nodes) {
        List<Long> ids = nodes.stream().map(Node::getId).toList();
        return nodeAliasRepository.findAllByNodeIdIn(ids).stream()
                .collect(Collectors.groupingBy(alias -> alias.getNode().getId()));
    }

    /** 노드 id → 그 노드의 <b>부모</b> 별칭 목록. 토큰 펼침이 건물 별칭 × 호실을 만들 때 쓴다. */
    private Map<Long, List<NodeAlias>> parentAliasesFor(List<Node> nodes) {
        List<Long> parentIds = nodes.stream()
                .map(Node::getParentNode)
                .filter(parent -> parent != null)
                .map(Node::getId)
                .distinct()
                .toList();
        if (parentIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<NodeAlias>> byParent = nodeAliasRepository.findAllByNodeIdIn(parentIds).stream()
                .collect(Collectors.groupingBy(alias -> alias.getNode().getId()));

        return nodes.stream()
                .filter(node -> node.getParentNode() != null)
                .filter(node -> byParent.containsKey(node.getParentNode().getId()))
                .collect(Collectors.toMap(Node::getId,
                        node -> byParent.get(node.getParentNode().getId())));
    }

    private Map<Long, Facility> facilitiesFor(List<Node> nodes) {
        List<Long> ids = nodes.stream().map(Node::getId).toList();
        return facilityRepository.findAllByNodeIdIn(ids).stream()
                .collect(Collectors.toMap(facility -> facility.getNode().getId(),
                        Function.identity(), (first, second) -> first));
    }
}
