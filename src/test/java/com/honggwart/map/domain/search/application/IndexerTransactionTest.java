package com.honggwart.map.domain.search.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.honggwart.map.admin.service.NodeCommandService;
import com.honggwart.map.global.config.ElasticsearchConfig;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.domain.search.application.SearchService;
import com.honggwart.map.support.IntegrationTestSupport;

/**
 * 트랜잭션 경계와 색인의 관계 검증 (SEARCH.md "검증 &gt; IndexerTransactionTest").
 *
 * <p>핵심은 <b>롤백된 변경이 ES에 남지 않는 것</b>이다. ES는 트랜잭션을 따라 되돌아가지 않으므로,
 * 커밋 전에 색인하면 실제로는 없는 노드가 검색 결과에 계속 나타난다.
 */
class IndexerTransactionTest extends IntegrationTestSupport {

    private static final String 고유_검색어 = "임시색인검증노드";

    @Autowired
    private NodeCommandService nodeCommandService;

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private SearchService searchService;

    @Autowired
    private NodeIndexer nodeIndexer;

    @Autowired
    private ElasticsearchConfig elasticsearchConfig;

    @Autowired
    private GraphRegistry graphRegistry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        elasticsearchConfig.createIndexIfAbsent();
        nodeIndexer.reindexAll();
        transactionTemplate = new TransactionTemplate(transactionManager);
    }

    private static Node newNode() {
        return Node.builder()
                .name(고유_검색어).displayName(고유_검색어)
                .lat(37.5511).lng(126.9250).floor(1)
                .nodeType(NodeType.POI).searchable(true)
                .build();
    }

    @Test
    @DisplayName("롤백되면 ES에 색인되지 않는다")
    void rollbackLeavesIndexUntouched() {
        transactionTemplate.execute(status -> {
            nodeCommandService.saveNode(newNode());
            status.setRollbackOnly();
            return null;
        });

        // AFTER_COMMIT이므로 리스너 자체가 호출되지 않는다.
        assertThat(searchService.autocomplete(고유_검색어, 10)).isEmpty();
        assertThat(nodeRepository.findAll())
                .noneMatch(node -> 고유_검색어.equals(node.getName()));
    }

    @Test
    @DisplayName("커밋되면 색인이 반영되어 즉시 검색된다")
    void commitMakesNodeImmediatelySearchable() {
        Long nodeId = null;
        try {
            Node saved = transactionTemplate.execute(status -> nodeCommandService.saveNode(newNode()));
            nodeId = saved.getId();

            // 동기 색인이므로 호출자가 결과를 기다린다 — 별도 대기 없이 바로 검색돼야 한다.
            List<NodeSuggestionResponse> suggestions = searchService.autocomplete(고유_검색어, 10);
            assertThat(suggestions).extracting(NodeSuggestionResponse::nodeId).contains(nodeId);
        } finally {
            if (nodeId != null) {
                nodeCommandService.deleteNode(nodeId);
            }
            graphRegistry.reload();
        }
    }

    @Test
    @DisplayName("노드를 삭제하면 색인에서도 사라진다")
    void deletionRemovesFromIndex() {
        Node saved = transactionTemplate.execute(status -> nodeCommandService.saveNode(newNode()));
        long nodeId = saved.getId();
        assertThat(searchService.autocomplete(고유_검색어, 10))
                .extracting(NodeSuggestionResponse::nodeId).contains(nodeId);

        nodeCommandService.deleteNode(nodeId);
        graphRegistry.reload();

        assertThat(searchService.autocomplete(고유_검색어, 10)).isEmpty();
    }

    @Test
    @DisplayName("searchable을 false로 바꾸면 색인에서 삭제된다")
    void turningOffSearchableRemovesFromIndex() {
        Node saved = transactionTemplate.execute(status -> nodeCommandService.saveNode(newNode()));
        long nodeId = saved.getId();
        try {
            assertThat(searchService.autocomplete(고유_검색어, 10)).isNotEmpty();

            transactionTemplate.execute(status -> {
                Node node = nodeRepository.findById(nodeId).orElseThrow();
                node.setSearchable(false);
                return nodeCommandService.saveNode(node);
            });

            // SEARCH.md §4: searchable이 true → false로 바뀐 경우도 삭제로 처리한다.
            assertThat(searchService.autocomplete(고유_검색어, 10)).isEmpty();
        } finally {
            nodeCommandService.deleteNode(nodeId);
            graphRegistry.reload();
        }
    }

    @Test
    @DisplayName("별칭을 추가하면 그 별칭으로도 검색된다")
    void addingAliasMakesItSearchable() {
        Node saved = transactionTemplate.execute(status -> nodeCommandService.saveNode(newNode()));
        long nodeId = saved.getId();
        try {
            // 노드 이름과 겹치는 글자가 없는 별칭을 쓴다. '임시별칭'처럼 앞글자가 겹치면
            // 별칭을 붙이기 전에도 노드 이름 토큰에 걸려 사전 조건이 성립하지 않는다.
            assertThat(searchService.autocomplete("제타오메가", 10)).isEmpty();

            nodeCommandService.addAlias(nodeId, "제타오메가");

            assertThat(searchService.autocomplete("제타오메가", 10))
                    .extracting(NodeSuggestionResponse::nodeId).contains(nodeId);
        } finally {
            nodeCommandService.deleteNode(nodeId);
            graphRegistry.reload();
        }
    }

    @Test
    @DisplayName("노드를 추가하면 그래프도 커밋 후 자동으로 다시 적재된다")
    void graphReloadsAfterCommit() {
        int before = graphRegistry.snapshot().nodeCount();
        Node saved = transactionTemplate.execute(status -> nodeCommandService.saveNode(newNode()));
        try {
            // GraphChangedEvent가 AFTER_COMMIT으로 reload를 부른다 — 수동 reload 없이 반영돼야 한다.
            assertThat(graphRegistry.snapshot().nodeCount()).isEqualTo(before + 1);
            assertThat(graphRegistry.snapshot().contains(saved.getId())).isTrue();
        } finally {
            nodeCommandService.deleteNode(saved.getId());
        }
        assertThat(graphRegistry.snapshot().nodeCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("롤백되면 그래프도 바뀌지 않는다")
    void rollbackLeavesGraphUntouched() {
        int before = graphRegistry.snapshot().nodeCount();

        transactionTemplate.execute(status -> {
            nodeCommandService.saveNode(newNode());
            status.setRollbackOnly();
            return null;
        });

        assertThat(graphRegistry.snapshot().nodeCount()).isEqualTo(before);
    }
}
