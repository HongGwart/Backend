package com.honggwart.map.global.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;

import com.honggwart.map.domain.search.domain.NodeDocument;
import com.honggwart.map.domain.search.application.NodeIndexer;

/**
 * ES 인덱스 부트스트랩 (SEARCH.md §2).
 *
 * <p>클라이언트 빈은 Spring Boot가 {@code spring.elasticsearch.uris}로 자동 구성하므로 여기서는
 * <b>인덱스 생성만</b> 책임진다.
 *
 * <p>기동 시 인덱스가 없으면 {@code es/nodes-settings.json}·{@code es/nodes-mappings.json}으로
 * 만든다. 이 설정이 빠진 채 색인이 시작되면 ES가 필드를 동적 매핑해버려 {@code ngram_tokens}가
 * 평범한 text 필드가 되고, <b>인덱스를 지우기 전까지 prefix 검색이 조용히 망가진다</b> —
 * 오류가 아니라 "검색 결과가 이상하다"로만 드러나므로 기동 시점에 확실히 만들어 둔다.
 */
@Configuration
public class ElasticsearchConfig implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchConfig.class);

    private final ElasticsearchOperations elasticsearchOperations;
    private final NodeIndexer nodeIndexer;

    public ElasticsearchConfig(ElasticsearchOperations elasticsearchOperations, NodeIndexer nodeIndexer) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.nodeIndexer = nodeIndexer;
    }

    @Override
    public void run(ApplicationArguments args) {
        createIndexIfAbsent();
        reindexIfEmpty();
    }

    /**
     * 색인이 비어 있으면 DB로부터 다시 채운다.
     *
     * <p>ES는 <b>파생 저장소</b>라 원천(PostgreSQL)으로부터 언제든 복원 가능해야 한다. 특히 시드는
     * Flyway가 DB에 직접 넣으므로 색인 이벤트가 발생하지 않는다 — 이 복구가 없으면 새 ES 볼륨으로
     * 기동했을 때 <b>오류 없이 검색 결과만 비는</b> 상태가 된다.
     *
     * <p>비어 있을 때만 수행하므로 재기동 비용은 없다. 색인이 남아 있는데 내용이 낡은 경우는
     * 관리자 API의 전체 재색인으로 처리한다(API.md §3).
     */
    private void reindexIfEmpty() {
        long documentCount = elasticsearchOperations.count(
                org.springframework.data.elasticsearch.client.elc.NativeQuery.builder()
                        .withQuery(query -> query.matchAll(match -> match))
                        .build(),
                NodeDocument.class);
        if (documentCount > 0) {
            return;
        }
        int indexed = nodeIndexer.reindexAll();
        log.info("색인이 비어 있어 DB로부터 {}건을 재색인했습니다", indexed);
    }

    /** 인덱스가 없으면 settings·mappings와 함께 생성한다. 이미 있으면 아무것도 하지 않는다. */
    public void createIndexIfAbsent() {
        IndexOperations indexOperations = elasticsearchOperations.indexOps(NodeDocument.class);
        if (indexOperations.exists()) {
            return;
        }
        indexOperations.createWithMapping();
        log.info("Elasticsearch 인덱스 'nodes'를 settings·mappings와 함께 생성했습니다");
    }
}
