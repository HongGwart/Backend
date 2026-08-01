package com.honggwart.map.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;

import com.honggwart.map.search.es.NodeDocument;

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

    public ElasticsearchConfig(ElasticsearchOperations elasticsearchOperations) {
        this.elasticsearchOperations = elasticsearchOperations;
    }

    @Override
    public void run(ApplicationArguments args) {
        createIndexIfAbsent();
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
