# SEARCH.md — 검색·자동완성 서비스

## 목표 (Goal)

**`searchable = true`인 `Node`**에 대한 prefix 자동완성을 Elasticsearch 기반으로 구현한다. 한 노드의 여러 표기(`'공학관 501호'` ≡ `'T동 501호'` ≡ `'T501'`)는 색인 시점에 토큰으로 미리 펼쳐 동일 `node_id`로 귀결되며, 노드 데이터 변경 시 트랜잭션 커밋 후 동기 이벤트로 ES 색인을 갱신한다. 검색 서비스는 인터페이스로 추상화해 향후 다른 구현체(Trie, DB LIKE 등)로 교체할 수 있도록 한다.

## 선행조건 (Prerequisites)

- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: ES 컨테이너 기동, `spring-boot-starter-data-elasticsearch` 의존성, application.yml의 `spring.elasticsearch.uris` 설정.
- [DATA_MODEL.md](DATA_MODEL.md) 완료: `Node`/`NodeAlias`/`Facility` 엔티티 및 시드 데이터.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/java/com/honggwart/map/config/ElasticsearchConfig.java` | 신규 | RestClient 빈, 인덱스 자동 생성 |
| `../src/main/java/com/honggwart/map/search/service/SearchService.java` | 신규 | 인터페이스 |
| `../src/main/java/com/honggwart/map/search/service/ESSearchService.java` | 신규 | ES 구현체 |
| `../src/main/java/com/honggwart/map/search/es/NodeDocument.java` | 신규 | ES 도큐먼트(`@Document(indexName = "nodes")`) |
| `../src/main/java/com/honggwart/map/search/es/NodeSearchRepository.java` | 신규 | Spring Data Elasticsearch 리포지토리 |
| `../src/main/java/com/honggwart/map/search/indexer/NodeIndexer.java` | 신규 | 트랜잭션 이벤트 리스너 |
| `../src/main/java/com/honggwart/map/search/indexer/NodePersistedEvent.java` | 신규 | 이벤트 객체 |
| `../src/main/java/com/honggwart/map/search/indexer/TokenGenerator.java` | 신규 | 색인용 토큰 펼침 |
| `../src/main/java/com/honggwart/map/search/api/dto/NodeSuggestion.java` | 신규 | 응답 DTO (한 줄 요약) |
| `../src/main/java/com/honggwart/map/search/api/dto/NodeDetail.java` | 신규 | 상세 응답 DTO |

(컨트롤러와 HTTP DTO는 [API.md](API.md)에서 정의)

## 구현 (Implementation)

### §1. SearchService 인터페이스

```java
public interface SearchService {
    List<NodeSuggestion> autocomplete(String query, int limit);
    Optional<NodeDetail> findById(long nodeId);
}
```

- 구현체: `ESSearchService` (1차 유일 구현).
- DI로 교체 가능. 향후 `InMemoryTrieSearchService` 등을 추가할 수 있도록 빈 등록 시 `@Primary` 또는 프로파일 분기 가능.

### §2. Elasticsearch 색인 설계

**인덱스명**: `nodes`

**색인 대상**: `node.searchable = true`인 노드**만**. 이 조건이 빠지면 곡선 표현용 `WAYPOINT`·`JUNCTION`이 자동완성 결과로 새어 나온다. 이전 설계에서는 "Place만 색인한다"는 구조가 이를 보장했지만, 이제는 **플래그로만 보장되므로 색인 경로(§4 리스너, §6 전체 재색인) 양쪽 모두에 조건을 건다.** Notion의 "각 노드는 검색이 불가능한 노드일 수 있다"가 이 플래그다.

**도큐먼트 구조**:

```json
{
  "node_id": 101,
  "node_type": "POI",
  "display_name": "공학관 501호",
  "tokens": ["공학관 501호", "T동 501호", "T501", "전자공학과 사무실"],
  "ngram_tokens": ["..."],
  "category": "CAFE",
  "weight": 1.0
}
```

`category`는 해당 노드에 `facility` 행이 있을 때만 채우고, 없으면 `null`이다([DATA_MODEL.md](DATA_MODEL.md) §2).

**Analyzer 설정**:

- 한글 분석기: 1차에는 `nori`(`nori_tokenizer`) 사용. 단 nori는 형태소 분석 중심이라 **NFC 정규화·공백 단일화 같은 전처리를 스스로 보장하지 않으므로**, nori 앞단에 `char_filter`를 두어 선처리한다(아래 settings 참조).
- `tokens` 필드: 색인 시점에 펼친 모든 표기를 그대로 색인. `keyword` + `normalizer`(공백·소문자 정규화 후 그대로 매칭).
- `ngram_tokens` 필드: prefix 자동완성용 `text` + `edge_ngram`(min=1, max=10). 색인/질의 analyzer를 분리하고 edge_ngram은 **색인 시점에만** 적용한다.
- 동의어 처리는 **색인 시점 토큰 확장에 의존**한다. ES synonym filter는 사용하지 않는다(일관성 단일 원천).

**입력 정규화 (질의·색인 양쪽 공통)**

동일한 `char_filter` 체인(`nfc_normalizer` → `squeeze_space`)을 keyword normalizer·index analyzer·search analyzer **세 곳 모두에 동일하게** 배치하여, NFC·공백 정규화가 색인·질의에서 항상 일치하도록 한다.

```json
{
  "settings": {
    "analysis": {
      "char_filter": {
        "nfc_normalizer": {          // 유니코드 NFC (합성)
          "type": "icu_normalizer",
          "name": "nfc",
          "mode": "compose"
        },
        "squeeze_space": {           // 다중 공백 → 단일 공백
          "type": "pattern_replace",
          "pattern": " +",
          "replacement": " "
        }
      },
      "filter": {
        "place_edge_ngram": { "type": "edge_ngram", "min_gram": 1, "max_gram": 10 }
      },
      "normalizer": {
        "place_keyword_normalizer": {        // tokens(keyword)용
          "type": "custom",
          "char_filter": ["nfc_normalizer", "squeeze_space"],
          "filter": ["lowercase"]            // 영문 소문자화는 토큰 필터로
        }
      },
      "analyzer": {
        "place_index_analyzer": {            // ngram_tokens 색인용
          "type": "custom",
          "char_filter": ["nfc_normalizer", "squeeze_space"],
          "tokenizer": "nori_tokenizer",
          "filter": ["lowercase", "place_edge_ngram"]
        },
        "place_search_analyzer": {           // ngram_tokens 질의용 (edge_ngram 미적용)
          "type": "custom",
          "char_filter": ["nfc_normalizer", "squeeze_space"],
          "tokenizer": "nori_tokenizer",
          "filter": ["lowercase"]
        }
      }
    }
  },
  "mappings": {
    "properties": {
      "tokens":       { "type": "keyword", "normalizer": "place_keyword_normalizer" },
      "ngram_tokens": { "type": "text",
                        "analyzer": "place_index_analyzer",
                        "search_analyzer": "place_search_analyzer" }
    }
  }
}
```

- **동일 변환 보장**: `["nfc_normalizer","squeeze_space"]` 체인이 keyword normalizer·index analyzer·search analyzer 세 곳에 동일하게 들어가므로 NFC·공백 정규화가 색인/질의에서 항상 일치.
- **edge_ngram은 색인 전용**: `place_search_analyzer`에는 `place_edge_ngram`을 넣지 않는다. 질의를 ngram으로 분해하면 매칭이 어긋난다(표준 자동완성 패턴).
- **소문자화**는 NFC와 분리해 `lowercase` 토큰 필터로 처리한다(`name: "nfc"`는 case fold를 하지 않음).
- **공백 정규화 ≠ 공백 제거**: `pattern_replace " +"→" "`는 다중 공백을 하나로 줄일 뿐 `"T 501"`을 `"T501"`로 만들지 않는다. `"T 501" ≡ "T501"` 등가는 §3 `TokenGenerator`의 토큰 펼침(두 변형을 모두 생성)이 담당한다. (cf. [../DRAFT.md](../DRAFT.md) §4.6)
- **선·후행 공백**: 위 패턴은 가장자리 단일 공백을 남기므로 필요 시 `trim` 토큰 필터를 추가하거나 §5의 컨트롤러 `trim`에 의존한다.
- **플러그인 의존성**: `icu_normalizer`는 `analysis-icu`, `nori_tokenizer`는 `analysis-nori` 플러그인이 ES 이미지에 설치돼 있어야 한다. 현재 [INFRASTRUCTURE.md](INFRASTRUCTURE.md)의 docker-compose는 순정 `elasticsearch:8.13.0`라 두 플러그인이 없으므로, **커스텀 이미지(플러그인 설치) 적용은 후속 과제**다.

### §3. TokenGenerator — 토큰 펼침 규칙

`Node(공학관 501호, 부모 상징 노드 별칭 = {공학관, T동, T})` 에 대해 생성할 토큰 목록:

| 패턴 | 예시 |
|------|------|
| 건물별칭 + 호실 + "호" | `공학관 501호`, `T동 501호`, `T 501호` |
| 건물별칭 + 호실 (공백 변형) | `공학관501호`, `t501`, `t 501` |
| 건물별칭 + 호실(번호만) | `공학관 501`, `T501` |
| 호실 단독 (가중치 ↓) | `501호`, `501` |
| 노드 고유명 | `전자공학과 사무실` (NodeAlias 중 해당 노드에 직접 연결된 것) |

`TokenGenerator.generate(Node node, List<NodeAlias> aliases, Node parentNode, List<NodeAlias> parentAliases)`는 위 패턴을 적용해 `List<String>`을 반환한다. 표의 "건물별칭"은 **부모 상징 노드(`node_type = SYMBOLIC`)의 별칭**을 뜻한다.

분기 규칙:
- `node_type = SYMBOLIC`(건물 등) → 자기 별칭(`공학관`, `T동`, `T`)과 `display_name`만. 호실 토큰은 만들지 않는다.
- `room_number IS NOT NULL`(강의실) → 위 표의 전체 패턴(부모 상징 노드 별칭 × 호실 조합).
- 그 외(편의시설·POI 등) → 노드 고유명 + 자기 별칭.

### §4. NodeIndexer — 색인 동기화

**전략**: 트랜잭션 커밋 후 동기 이벤트 결합도 객체.

```
1. NodeService(또는 AdminController의 변경 핸들러)에서
   Node/NodeAlias/Facility 저장 직후 NodePersistedEvent(nodeId) 발행.
2. @TransactionalEventListener(phase = AFTER_COMMIT) 메서드가 이벤트 수신.
3. NodeRepository 등으로 Node + aliases + parent + parent aliases + facility 조회.
4. TokenGenerator.generate(...) → tokens 리스트.
5. NodeDocument 생성 후 NodeSearchRepository.save(...) (upsert).
6. 동기 실행이므로 트랜잭션 호출자가 결과를 기다림.
7. 실패 시 1차에서는 로그만 남기고 알림/재시도 미구현.
```

**삭제**: `NodeDeletedEvent(nodeId)`도 동일한 패턴으로 처리. 리스너가 `NodeSearchRepository.deleteById(nodeId)`. `searchable`이 true → false로 바뀐 경우도 삭제로 처리한다.

### §5. ESSearchService — 자동완성 구현

```
autocomplete(query, limit):
  1. 질의 정규화(NFC, 소문자, 공백 단일화) — §2의 char_filter 체인(NFC + 공백)과 lowercase 필터가 색인·질의에 동일 적용되므로 클라이언트 측은 trim만.
  2. ES match_phrase_prefix 또는 multi_match(tokens + ngram_tokens, type=bool_prefix) 쿼리.
  3. 결과 hits에서 node_id 추출.
  4. node_id 기준 distinct + weight 기준 정렬 (같은 node_id가 여러 토큰으로 매칭되더라도 한 줄로).
  5. 상위 limit개를 NodeSuggestion DTO로 반환.

findById(nodeId):
  - ES가 아닌 NodeRepository(JPA)에서 단일 조회. parent·ENTRANCE 자식·facility 요약 동봉.
  - ES는 검색용이고 상세 조회는 RDB가 진실의 원천.
```

### §6. 전체 재색인

운영 중 색인이 깨지거나 토큰 규칙이 바뀌었을 때를 대비해 전체 재색인 기능을 노출한다. 트리거(엔드포인트)는 [API.md](API.md)의 관리자 API에서 정의되며, 본 영역은 다음 메서드만 제공한다.

```java
class NodeIndexer {
    void reindexAll(); // searchable=true인 전체 Node를 순회하며 색인. 비용이 크므로 운영용.
}
```

## 검증 (Verification)

### 단위 테스트
- `TokenGeneratorTest`:
  - `Node(공학관 501호, room_number=501)` + 부모 별칭(`T동`,`T`) → 토큰에 `T501`, `공학관 501호`, `T동 501호` 등이 모두 포함.
  - `Node(공학관, node_type=SYMBOLIC)` + aliases → `공학관`, `T동`, `T`만 (호실 토큰 없음).
  - `searchable=false`인 WAYPOINT는 색인 대상에서 제외되는지.

### 통합 테스트 (Testcontainers, ES 컨테이너 사용)
- `SearchIntegrationTest`:
  - 시드 데이터 적재 후 `/api/search/autocomplete?q=T`(엔드포인트는 [API.md](API.md)에 정의) 호출 → "공학관 501호", "공학관 401호" 등이 응답에 포함되고, 같은 nodeId의 토큰이 중복으로 나타나지 않는지(distinct).
  - 한글 prefix(`q=공학`) 호출 → 건물·강의실이 모두 후보로 나타나는지.
- `IndexerTransactionTest`:
  - NodeService가 트랜잭션 안에서 Node를 저장하고 롤백 → ES에는 색인되지 않음.
  - 정상 커밋 → 색인 반영 후 즉시 `SearchService.autocomplete`로 검색 가능.

### 수동 검증
- `curl "http://localhost:8080/api/search/autocomplete?q=공학"` → JSON suggestions에 공학관 등 후보 노출.

## 참조 (References)

- HTTP 계약: [API.md](API.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 설계 배경(왜 ES + 인터페이스인가): [../DRAFT.md](../DRAFT.md) §4
