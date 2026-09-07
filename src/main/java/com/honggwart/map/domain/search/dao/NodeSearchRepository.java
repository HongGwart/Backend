package com.honggwart.map.domain.search.dao;

import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

import com.honggwart.map.domain.search.domain.NodeDocument;

/** ES 도큐먼트 CRUD. 질의는 {@code ESSearchService}가 NativeQuery로 직접 만든다. */
public interface NodeSearchRepository extends ElasticsearchRepository<NodeDocument, String> {
}
