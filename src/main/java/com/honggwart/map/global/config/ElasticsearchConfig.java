package com.honggwart.map.global.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;

import com.honggwart.map.domain.search.domain.NodeDocument;
import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.domain.search.application.PlaceIndexSync;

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
    private final PlaceIndexSync placeIndex;
    private final boolean placesEnabled;

    public ElasticsearchConfig(ElasticsearchOperations elasticsearchOperations, NodeIndexer nodeIndexer,
                               PlaceIndexSync placeIndex,
                               @Value("${app.places.enabled:false}") boolean placesEnabled) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.nodeIndexer = nodeIndexer;
        this.placeIndex = placeIndex;
        this.placesEnabled = placesEnabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        createIndexIfAbsent();
        if (placesEnabled) {
            // Unmapped nodes remain searchable through the legacy index. Its
            // initialization cannot be skipped or hidden by a usable place alias.
            int nodes = nodeIndexer.reindexLegacyNodes();
            log.info("Elasticsearch 미매핑 검색용 노드 색인을 동기화했습니다: {}건", nodes);
            try {
                int places = placeIndex.rebuild();
                log.info("Elasticsearch 장소 색인을 DB 기준으로 동기화했습니다: {}건", places);
            }
            catch (RuntimeException failure) {
                if (!placeIndex.available()) throw failure;
                log.warn("Place rebuild failed; serving previous alias while the durable retry queue recovers it.");
            }
            return;
        }
        reconcileIndexWithDatabase();
    }

    /**
     * DB를 진실의 원천으로 삼아 기동 시 검색 색인을 맞춘다.
     *
     * <p>ES는 <b>파생 저장소</b>다. Flyway처럼 애플리케이션 이벤트를 거치지 않는 DB 변경 뒤에도
     * 삭제된 문서가 ES에 남지 않도록 전체 내용을 교체한다. 캠퍼스 규모에서는 기동 시 한 번의
     * 전체 재색인 비용보다 RDB와 검색 결과가 어긋나지 않는 것이 더 중요하다.
     */
    private void reconcileIndexWithDatabase() {
        int indexed = nodeIndexer.reindexAll();
        log.info("Elasticsearch 색인을 DB 기준으로 동기화했습니다: {}건", indexed);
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
