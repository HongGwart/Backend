package com.honggwart.map.search.indexer;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.facility.Facility;
import com.honggwart.map.domain.facility.FacilityRepository;
import com.honggwart.map.domain.node.Node;
import com.honggwart.map.domain.node.NodeAlias;
import com.honggwart.map.domain.node.NodeAliasRepository;
import com.honggwart.map.domain.node.NodeRepository;
import com.honggwart.map.search.es.NodeDocument;
import com.honggwart.map.search.es.NodeSearchRepository;

/**
 * ES 색인 동기화 (SEARCH.md §4·§6).
 *
 * <p>이번 단계는 <b>전체 재색인</b>과 단건 색인/삭제까지다. 트랜잭션 커밋 후 이벤트 수신은
 * 다음 단계에서 붙인다.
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

    public NodeIndexer(NodeRepository nodeRepository,
                       NodeAliasRepository nodeAliasRepository,
                       FacilityRepository facilityRepository,
                       NodeSearchRepository nodeSearchRepository) {
        this.nodeRepository = nodeRepository;
        this.nodeAliasRepository = nodeAliasRepository;
        this.facilityRepository = facilityRepository;
        this.nodeSearchRepository = nodeSearchRepository;
    }

    /**
     * {@code searchable = true}인 전체 노드를 재색인한다 (SEARCH.md §6).
     *
     * <p>비용이 크므로 운영용이다. 노드별로 조회하면 노드 수만큼 쿼리가 나가므로
     * 별칭·시설을 한 번에 읽어 메모리에서 묶는다.
     */
    @Transactional(readOnly = true)
    public int reindexAll() {
        // 색인 대상 조건은 여기에도 반드시 건다(SEARCH.md §2 — 색인 경로 양쪽 모두).
        List<Node> targets = nodeRepository.findAllBySearchableTrue();
        if (targets.isEmpty()) {
            nodeSearchRepository.deleteAll();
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
        log.info("전체 재색인 완료: {}건", documents.size());
        return documents.size();
    }

    /** 단건 색인. {@code searchable=false}이거나 토큰이 없으면 색인 대신 삭제한다. */
    @Transactional(readOnly = true)
    public void index(long nodeId) {
        Node node = nodeRepository.findById(nodeId).orElse(null);
        if (node == null || !node.isSearchable()) {
            // searchable이 true → false로 바뀐 경우도 삭제로 처리한다(SEARCH.md §4).
            delete(nodeId);
            return;
        }
        List<Node> single = List.of(node);
        NodeDocument document = toDocument(node,
                aliasesFor(single), parentAliasesFor(single), facilitiesFor(single));
        if (document.getTokens().isEmpty()) {
            delete(nodeId);
            return;
        }
        nodeSearchRepository.save(document);
    }

    public void delete(long nodeId) {
        nodeSearchRepository.deleteById(String.valueOf(nodeId));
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
