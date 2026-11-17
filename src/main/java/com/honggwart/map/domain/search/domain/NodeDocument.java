package com.honggwart.map.domain.search.domain;

import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Mapping;
import org.springframework.data.elasticsearch.annotations.Setting;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * ES 색인 도큐먼트 (SEARCH.md §2).
 *
 * <p><b>노드 하나당 도큐먼트 하나다.</b> 여러 표기는 {@code tokens} 배열로 펼쳐 담기므로,
 * 같은 노드가 여러 토큰에 걸려도 히트는 하나다 — §5의 "node_id 기준 distinct"가 구조적으로
 * 보장되는 이유다.
 *
 * <p>settings·mappings는 {@code es/nodes-*.json}에 두고 애너테이션으로 참조한다. SEARCH.md §2의
 * JSON을 그대로 옮긴 것이며, 문서와 코드에 같은 설정을 두 번 적지 않기 위함이다.
 *
 * <p>{@code createIndex = false}: 자동 생성에 맡기지 않고 {@link com.honggwart.map.global.config.ElasticsearchConfig}가
 * 기동 시 명시적으로 만든다. 리포지토리 초기화 타이밍에 의존하면 인덱스가 언제 생기는지가
 * 불명확해지고, 생성 실패가 조용히 넘어갈 수 있다.
 */
@Document(indexName = "nodes", createIndex = false)
@Setting(settingPath = "es/nodes-settings.json")
@Mapping(mappingPath = "es/nodes-mappings.json")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class NodeDocument {

    /** {@code _id} = node id 문자열. 같은 노드를 다시 색인하면 upsert된다. */
    @Id
    private String id;

    @Field(name = "node_id", type = FieldType.Long)
    private Long nodeId;

    @Field(name = "node_type", type = FieldType.Keyword)
    private String nodeType;

    @Field(name = "display_name", type = FieldType.Keyword)
    private String displayName;

    /** 색인 시점에 펼친 모든 표기. keyword + normalizer로 정규화 후 그대로 매칭한다. */
    @Field(name = "tokens", type = FieldType.Keyword)
    private List<String> tokens;

    /** 형태소 기반 보조 검색용. edge_ngram은 <b>색인 시점에만</b> 적용된다(§2). */
    @Field(name = "ngram_tokens", type = FieldType.Text)
    private List<String> ngramTokens;

    /** 해당 노드에 facility 행이 있을 때만 채워진다. 없으면 null (DATA_MODEL.md §2). */
    @Field(name = "category", type = FieldType.Keyword)
    private String category;

    @Field(name = "weight", type = FieldType.Float)
    private Float weight;
}
