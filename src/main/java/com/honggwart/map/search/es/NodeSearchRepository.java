package com.honggwart.map.search.es;

import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

/** ES 도큐먼트 CRUD. 질의는 {@code ESSearchService}가 NativeQuery로 직접 만든다. */
public interface NodeSearchRepository extends ElasticsearchRepository<NodeDocument, String> {
}
