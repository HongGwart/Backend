# SEARCH.md — 검색·자동완성 서비스

## 목표 (Goal)

Elasticsearch로 prefix 자동완성을 제공한다. `PLACE_MODEL_ENABLED=false`에서는 `node.searchable=true`인 물리 노드를 검색한다. 활성화하면 검수한 검색 가능 장소를 한 건씩 반환하고, 아직 장소에 연결하지 않은 검색 가능 노드도 기존 ID로 반환한다. 미확정 소속을 추정하거나 같은 이름이라는 이유로 검색 결과를 숨기지 않는다.

한 노드·장소의 여러 표기(`'공학관 501호'` ≡ `'T동 501호'` ≡ `'T501'`)는 색인 시점에 토큰으로 펼친다. 트랜잭션 커밋 후 이벤트로 색인을 갱신하며, 노드 인덱스는 장소 기능 활성화 후에도 유지한다. 현행 HTTP 계약은 [장소 API](../docs/PLACE_MODEL_API.md), 검수 범위와 전환 조건은 [전환 절차](../docs/PLACE_MODEL_MIGRATION.md)를 따른다.

## 선행조건 (Prerequisites)

- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: ES 컨테이너 기동, `spring-boot-starter-data-elasticsearch` 의존성, application.yml의 `spring.elasticsearch.uris` 설정.
- [DATA_MODEL.md](DATA_MODEL.md) 완료: `Node`/`NodeAlias`/`Facility` 엔티티 및 시드 데이터.

## 주요 구현 파일

아래 경로는 `src/main/java/com/honggwart/map/` 기준이다.

| 경로 | 역할 |
|------|------|
| `global/config/ElasticsearchConfig.java` | 노드 인덱스 생성과 활성 모드별 기동 시 동기화 |
| `domain/search/application/SearchService.java`, `ESSearchService.java` | 검색 인터페이스와 장소·미매핑 노드 결과 병합 |
| `domain/search/domain/NodeDocument.java`, `PlaceDocument.java` | 물리 노드 문서와 장소 문서 |
| `domain/search/application/NodeIndexer.java` | 두 모드 모두 노드 변경·삭제·부모 별칭 동기화 |
| `domain/search/application/PlaceSearchIndexer.java`, `PlaceIndexSync.java` | 장소 색인 생성·alias 전환·활성 모드 증분 갱신과 재시도 |
| `domain/place/application/PlaceCatalog.java` | 같은 DB 스냅샷에서 검색 가능 장소와 미매핑 노드 조회 |
| `domain/search/domain/TokenGenerator.java`, `PlaceTokenGenerator.java` | 노드·장소 토큰 펼침 |
| `domain/search/dto/response/NodeSuggestionResponse.java`, `NodeDetailResponse.java` | 검색·상세 응답 |

## 구현 (Implementation)

### §1. SearchService 인터페이스

```java
public interface SearchService {
    List<NodeSuggestionResponse> autocomplete(String query, int limit);
    Optional<NodeDetailResponse> findById(long nodeId);
}
```

- 구현체: `ESSearchService` (1차 유일 구현).
- DI로 교체 가능. 향후 `InMemoryTrieSearchService` 등을 추가할 수 있도록 빈 등록 시 `@Primary` 또는 프로파일 분기 가능.

### §2. Elasticsearch 색인 설계

| 인덱스/alias | 문서 기준 | 활성 모드의 공개 검색 대상 |
| --- | --- | --- |
| `nodes` | `node.searchable=true`인 노드, `_id=nodeId` | 현재 DB에서 검색 가능하고 `place_node`에 없는 노드만 |
| `places-current` → `places-v1-<UUID>` | `place.searchable=true`, `status=ACTIVE`인 장소, `_id=placeId` | 현재 DB에서도 검색 가능한 활성 장소만 |

`nodes` 인덱스에는 매핑된 문도 유지하지만 장소 모드의 질의에서 제외한다. 장소를 숨기거나 보관해도 소속이 유지되는 문은 미매핑 결과로 다시 보여주지 않는다. 노드 색인의 `searchable` 조건은 변경 이벤트와 전체 재색인 모두에 적용한다. 장소 노출은 개별 문이 아닌 `place.searchable`로 판단한다.

**노드 도큐먼트 구조**:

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

장소 문서는 `place_id`, 고정 대표 `node_id`, `place_kind`, `entrance_count`와 공통 표시명·토큰·카테고리를 저장한다. 한 장소의 문별 별칭은 합치되 토큰 중복을 제거한다. 미확정 노드를 색인하기 위해 가짜 장소 UUID나 장소 행을 생성하지 않는다.

**Analyzer 설정**:

- 한글 분석기: 1차에는 `nori`(`nori_tokenizer`) 사용. 단 nori는 형태소 분석 중심이라 **NFC 정규화·공백 단일화 같은 전처리를 스스로 보장하지 않으므로**, nori 앞단에 `char_filter`를 두어 선처리한다(아래 settings 참조).
- `tokens` 필드: 색인 시점에 펼친 모든 표기를 그대로 색인. `keyword` + `normalizer`이며 `term` 완전 일치와 `prefix` 앞부분 일치에 사용한다.
- `ngram_tokens` 필드: 형태소 기반 보조 검색용 `text` + `edge_ngram`(min=1, max=10). 색인/질의 analyzer를 분리하고 edge_ngram은 **색인 시점에만** 적용한다. 전체 문자열의 앞부분 일치는 `tokens`를 사용하므로 형태소 분해나 이 필드의 10자 제한에 의존하지 않는다.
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
- **플러그인 의존성**: `icu_normalizer`는 `analysis-icu`, `nori_tokenizer`는 `analysis-nori` 플러그인이 필요하다. 현재 `docker/elasticsearch/Dockerfile`은 두 플러그인을 설치한 Elasticsearch 9.2.8 이미지를 만들며 서비스와 Testcontainers가 같은 구성을 사용한다.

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

**전략**: 트랜잭션 커밋 후 동기 이벤트로 갱신한다. 노드 색인은 두 모드 모두 유지한다.

```
1. NodeService(또는 AdminController의 변경 핸들러)에서
   Node/NodeAlias/Facility 저장 직후 NodePersistedEvent(nodeId) 발행.
2. @TransactionalEventListener(phase = AFTER_COMMIT) 메서드가 이벤트 수신.
3. 변경 노드와 직계 자식의 Node + aliases + parent + parent aliases + facility 조회.
4. TokenGenerator.generate(...) → tokens 리스트.
5. NodeDocument 생성 후 upsert. 검색 불가/빈 토큰 문서는 삭제.
6. 동기 실행이므로 트랜잭션 호출자가 결과를 기다림.
7. 장소 모드에서는 영향받는 장소도 별도 갱신.
```

**삭제**: `NodeDeletedEvent(nodeId)`도 동일한 패턴으로 처리. 리스너가 `NodeSearchRepository.deleteById(nodeId)`. `searchable`이 true → false로 바뀐 경우도 삭제로 처리한다.

부모 이름·별칭은 직계 호실의 토큰에 포함되므로 부모 이벤트에서 미매핑 자식도 갱신한다. `PlaceChangedEvent`는 활성 모드에서 장소 색인을 갱신하며, 건물 장소의 변경은 자식 장소 토큰도 갱신한다. 장소 삭제는 삭제 전 UUID를 이벤트로 전달한다.

실패 처리는 두 경로가 다르다. **노드 색인 실패는 로그를 남기고 전체 재색인으로 복구**한다. **장소 색인 실패는 DB 큐에 기록하고 활성 모드에서 재시도**한다. 장소 재시도가 노드 색인 실패까지 자동 복구하는 것은 아니다.

### §5. ESSearchService — 자동완성 구현

```
autocomplete(query, limit):
  1. 검색 서비스에서 trim, 연속 공백 축소, NFC 정규화, Locale.ROOT 소문자 변환.
     term/prefix에는 이 문자열을 그대로 사용한다. 공백 제거·오타 보정·초성 생성은 하지 않는다.
  2. 아래 조건을 constant_score로 감싸고 dis_max(tie_breaker=0)로 가장 높은 점수만 선택한다.
     - tokens term 완전 일치: 4점
     - tokens prefix + 건물(place_kind=BUILDING 또는 노드 인덱스의 node_type=SYMBOLIC): 3점
     - tokens prefix 앞부분 일치: 2점
     - ngram_tokens AND match 형태소 일치: 1점
  3. 비활성 모드: nodes에서 node_id 중복을 제거하고 반환.
  4. 활성 모드:
     - 한 DB 스냅샷에서 검색 가능한 활성 장소 UUID와 미매핑 searchable node ID 목록 조회.
     - 각 ES 질의의 필터에 해당 목록을 넣고 장소·노드 각각 상위 limit개 조회.
     - 장소 UUID / 미매핑 node ID 기준으로 합침.
     - score 내림차순, 동점이면 장소 우선 → UUID 오름차순 → 숫자 node ID 오름차순.
     - 합친 최종 항목에 limit 적용. 미매핑 결과는 placeId/placeKind/entranceCount=null.

findById(nodeId):
  - ES가 아닌 NodeRepository(JPA)에서 단일 조회.
  - 활성 모드의 매핑된 노드는 placeId와 장소의 전체 접근점, 그 외에는 기존 직계 ENTRANCE 자식 반환.
  - ES는 검색용이고 상세 조회는 RDB가 진실의 원천.
```

매핑된 문을 ES 상위 결과를 가져온 뒤 제거하면 미매핑 후보가 `limit` 밖으로 밀려날 수 있으므로 필터를 먼저 적용한다. 같은 이름의 별개 방과 보류 노드는 독립 결과다. 응답 스키마는 기존 nullable 장소 필드를 그대로 사용한다.

활성 모드는 요청당 SQL 2회와 최대 ES 검색 2회를 수행한다. 두 인덱스 모두 동일한 4·3·2·1점 체계를 사용하므로 문서 통계나 반복된 호실 토큰이 일치 단계의 우선순위를 뒤집지 않는다. 같은 단계 안에서는 위의 동점 정렬을 사용한다. `인문사회`는 A·B·C·D동을 소속 호실보다 먼저 반환하고, 정확히 일치하는 호실 표기는 건물의 앞부분 일치보다 우선한다. 일치한 표기의 개수는 점수를 더하지 않는다.

이 변경은 기존 필드의 질의만 바꾸며 DB 데이터·스키마, ES 매핑·분석기, HTTP 응답 구조는 변경하지 않는다. 질의 변경 자체에 재색인은 필요하지 않지만 서버 기동 시 기존 색인 동기화는 실행된다. 별칭은 DB에 등록되어 해당 환경의 ES에 동기화되어 있어야 한다. keyword `prefix`는 ES의 `search.allow_expensive_queries=false` 설정에서 차단될 수 있으며, 애플리케이션은 이 설정을 자동 완화하지 않는다.

### §6. 전체 재색인

| API | 동작 | 응답 `indexed` |
| --- | --- | --- |
| `POST /api/admin/index/reindex`, 플래그 false | 노드 색인 재생성 | 노드 문서 수 |
| `POST /api/admin/index/reindex`, 플래그 true | 노드 색인과 장소 색인 재생성 | 장소 문서 수만 반환 |
| `POST /api/admin/index/places/reindex`, 두 모드 모두 | 새 장소 인덱스 검증 후 `places-current` alias 교체 | 장소 문서 수 |

`indexed`는 장소와 미매핑 노드 결과의 합계나 데이터 검수 완료 건수가 아니다. 장소 색인의 alias 전환은 이전 장소 인덱스를 보존하며 공개 검색 플래그를 바꾸지 않는다.

서버 기동 시에도 노드 인덱스를 생성·동기화하고, 활성 모드에서는 장소 색인도 동기화한다. 검수 범위와 미확정 노드의 검색 보존을 확인한 뒤 기능을 전환한다. `mappingReadyForActivation`은 같은 번호의 별개 방을 각각 ROOM으로 매핑한 경우에도 false일 수 있으므로, [진단 해석과 전환 절차](../docs/PLACE_MODEL_MIGRATION.md)에 따라 검수 증거와 실제 검색·그래프 결과를 함께 기록한다.

## 검증 (Verification)

### 단위 테스트
- `TokenGeneratorTest`:
  - `Node(공학관 501호, room_number=501)` + 부모 별칭(`T동`,`T`) → 토큰에 `T501`, `공학관 501호`, `T동 501호` 등이 모두 포함.
  - `Node(공학관, node_type=SYMBOLIC)` + aliases → `공학관`, `T동`, `T`만 (호실 토큰 없음).
  - `searchable=false`인 WAYPOINT는 색인 대상에서 제외되는지.

### 통합 테스트 (Testcontainers, ES 컨테이너 사용)
- `PrefixSearchIntegrationTest`:
  - 21개 동과 22개 정식 명칭 별칭, 다수의 소속 호실을 합성 데이터로 만들고 장소·기존 노드 검색 양쪽을 검증.
  - `인문사회`, `이천득`, `제2강의`, `제4공학`의 건물 우선 노출과 완전 일치 호실의 최우선 노출.
  - Nori 보조 검색, NFC·대소문자·공백 정규화, 10자를 넘는 부분 입력, 기존 호실 표기, 빈/없는 검색어 및 안정적인 limit·동점 정렬.
- `SearchIntegrationTest`:
  - 시드 데이터 적재 후 `/api/search/autocomplete?q=T`(엔드포인트는 [API.md](API.md)에 정의) 호출 → "공학관 501호", "공학관 401호" 등이 응답에 포함되고, 같은 nodeId의 토큰이 중복으로 나타나지 않는지(distinct).
  - 한글 prefix(`q=공학`) 호출 → 건물·강의실이 모두 후보로 나타나는지.
- `IndexerTransactionTest`:
  - NodeService가 트랜잭션 안에서 Node를 저장하고 롤백 → ES에는 색인되지 않음.
  - 정상 커밋 → 색인 반영 후 즉시 `SearchService.autocomplete`로 검색 가능.
- `PlaceSearchIntegrationTest`:
  - 같은 장소의 여러 문은 한 결과이고, 미매핑 호실·출입구는 원래 노드 ID로 검색 가능.
  - 장소·미매핑 결과를 합친 순서와 최종 limit가 안정적이며 매핑된 문은 중복되지 않음.
  - DB의 현재 검색 가능 여부·소속·보관 상태가 오래된 ES 문서보다 우선함.
  - 노드 이름·삭제와 부모 별칭 변경이 미매핑 검색에도 반영됨.
  - 장소 매핑을 제거한 뒤에도 남아 있는 검색 가능 물리 노드는 검색되며, 장소 색인 실패 재시도는 별도로 검증.

### 수동 검증
- `curl "http://localhost:8080/api/search/autocomplete?q=공학"` → JSON suggestions에 공학관 등 후보 노출.

## 참조 (References)

- HTTP 계약: [API.md](API.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 설계 배경(왜 ES + 인터페이스인가): [../DRAFT.md](../DRAFT.md) §4
