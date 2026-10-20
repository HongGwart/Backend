package com.honggwart.map.domain.search.domain;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Mapping;
import org.springframework.data.elasticsearch.annotations.Setting;

/** One document per logical place. The annotation names the atomic read/write alias. */
@Document(indexName = PlaceDocument.ALIAS, createIndex = false)
@Setting(settingPath = "es/nodes-settings.json")
@Mapping(mappingPath = "es/places-mappings.json")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlaceDocument {
    public static final String ALIAS = "places-current";
    @Id private String id;
    @Field(name = "place_id", type = FieldType.Keyword) private String placeId;
    @Field(name = "node_id", type = FieldType.Long) private Long nodeId;
    @Field(name = "node_type", type = FieldType.Keyword) private String nodeType;
    @Field(name = "place_kind", type = FieldType.Keyword) private String placeKind;
    @Field(name = "display_name", type = FieldType.Keyword) private String displayName;
    @Field(name = "entrance_count", type = FieldType.Integer) private Integer entranceCount;
    @Field(name = "tokens", type = FieldType.Keyword) private List<String> tokens;
    @Field(name = "ngram_tokens", type = FieldType.Text) private List<String> ngramTokens;
    @Field(name = "category", type = FieldType.Keyword) private String category;
}
