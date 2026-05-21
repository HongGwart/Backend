# SEARCH.md — 검색·자동완성 서비스

## 목표 (Goal)

`Place`에 대한 prefix 자동완성을 Elasticsearch 기반으로 구현한다. 한 장소의 여러 표기(`'공학관 501호'` ≡ `'T동 501호'` ≡ `'T501'`)는 색인 시점에 토큰으로 미리 펼쳐 동일 `place_id`로 귀결되며, Place 데이터 변경 시 트랜잭션 커밋 후 동기 이벤트로 ES 색인을 갱신한다. 검색 서비스는 인터페이스로 추상화해 향후 다른 구현체(Trie, DB LIKE 등)로 교체할 수 있도록 한다.

## 선행조건 (Prerequisites)

- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: ES 컨테이너 기동, `spring-boot-starter-data-elasticsearch` 의존성, application.yml의 `spring.elasticsearch.uris` 설정.
- [DATA_MODEL.md](DATA_MODEL.md) 완료: `Place`/`PlaceAlias`/`PlaceEntrance` 엔티티 및 시드 데이터.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/java/com/honggwart/map/config/ElasticsearchConfig.java` | 신규 | RestClient 빈, 인덱스 자동 생성 |
| `../src/main/java/com/honggwart/map/search/service/SearchService.java` | 신규 | 인터페이스 |
| `../src/main/java/com/honggwart/map/search/service/ESSearchService.java` | 신규 | ES 구현체 |
| `../src/main/java/com/honggwart/map/search/es/PlaceDocument.java` | 신규 | ES 도큐먼트(`@Document(indexName = "places")`) |
| `../src/main/java/com/honggwart/map/search/es/PlaceSearchRepository.java` | 신규 | Spring Data Elasticsearch 리포지토리 |
| `../src/main/java/com/honggwart/map/search/indexer/PlaceIndexer.java` | 신규 | 트랜잭션 이벤트 리스너 |
| `../src/main/java/com/honggwart/map/search/indexer/PlacePersistedEvent.java` | 신규 | 이벤트 객체 |
| `../src/main/java/com/honggwart/map/search/indexer/TokenGenerator.java` | 신규 | 색인용 토큰 펼침 |
| `../src/main/java/com/honggwart/map/search/api/dto/PlaceSuggestion.java` | 신규 | 응답 DTO (한 줄 요약) |
| `../src/main/java/com/honggwart/map/search/api/dto/PlaceDetail.java` | 신규 | 상세 응답 DTO |

(컨트롤러와 HTTP DTO는 [API.md](API.md)에서 정의)

## 구현 (Implementation)

### §1. SearchService 인터페이스

```java
public interface SearchService {
    List<PlaceSuggestion> autocomplete(String query, int limit);
    Optional<PlaceDetail> findById(long placeId);
}
```

- 구현체: `ESSearchService` (1차 유일 구현).
- DI로 교체 가능. 향후 `InMemoryTrieSearchService` 등을 추가할 수 있도록 빈 등록 시 `@Primary` 또는 프로파일 분기 가능.

### §2. Elasticsearch 색인 설계

**인덱스명**: `places`

**도큐먼트 구조**:

```json
{
  "place_id": 101,
  "kind": "ROOM",
  "display_name": "공학관 501호",
  "tokens": ["공학관 501호", "T동 501호", "T501", "전자공학과 사무실"],
  "ngram_tokens": ["..."],
  "category": "OFFICE",
  "weight": 1.0
}
```

**Analyzer 설정**:

- 한글 분석기: `nori` (Elasticsearch nori plugin) 또는 standard + ngram 조합. 1차에는 nori 사용.
- `tokens` 필드: 색인 시점에 펼친 모든 표기를 그대로 색인. analyzer는 keyword에 가까운 형태(공백·소문자 정규화 후 그대로).
- `ngram_tokens` 필드: prefix 자동완성용 `edge_ngram` analyzer (min=1, max=10).
- 동의어 처리는 **색인 시점 토큰 확장에 의존**한다. ES synonym filter는 사용하지 않는다(일관성 단일 원천).

**입력 정규화 (질의·색인 양쪽 공통)**

- 유니코드 NFC.
- 영문 소문자화.
- 공백 제거 또는 단일화.
- analyzer chain에서 일괄 처리하여 색인·질의 시 동일 변환 보장.

### §3. TokenGenerator — 토큰 펼침 규칙

`Place(공학관 501호, building 별칭 = {공학관, T동, T})` 에 대해 생성할 토큰 목록:

| 패턴 | 예시 |
|------|------|
| 건물별칭 + 호실 + "호" | `공학관 501호`, `T동 501호`, `T 501호` |
| 건물별칭 + 호실 (공백 변형) | `공학관501호`, `t501`, `t 501` |
| 건물별칭 + 호실(번호만) | `공학관 501`, `T501` |
| 호실 단독 (가중치 ↓) | `501호`, `501` |
| 장소 고유명 | `전자공학과 사무실` (PlaceAlias 중 ROOM에 직접 연결된 것) |

`TokenGenerator.generate(Place place, List<PlaceAlias> aliases, Place parentBuilding, List<PlaceAlias> parentAliases)`는 위 패턴을 적용해 `List<String>`을 반환한다.

`kind = BUILDING`인 경우는 건물 별칭 자체(`공학관`, `T동`, `T`)와 `display_name`만.
`kind = FACILITY`인 경우는 장소 고유명 + 별칭.

### §4. PlaceIndexer — 색인 동기화

**전략**: 트랜잭션 커밋 후 동기 이벤트 결합도 객체.

```
1. PlaceService(또는 AdminController의 변경 핸들러)에서
   Place/Alias/Entrance 저장 직후 PlacePersistedEvent(placeId) 발행.
2. @TransactionalEventListener(phase = AFTER_COMMIT) 메서드가 이벤트 수신.
3. PlaceRepository 등으로 Place + aliases + parent + parent aliases 조회.
4. TokenGenerator.generate(...) → tokens 리스트.
5. PlaceDocument 생성 후 PlaceSearchRepository.save(...) (upsert).
6. 동기 실행이므로 트랜잭션 호출자가 결과를 기다림.
7. 실패 시 1차에서는 로그만 남기고 알림/재시도 미구현.
```

**삭제**: `PlaceDeletedEvent(placeId)`도 동일한 패턴으로 처리. 리스너가 `PlaceSearchRepository.deleteById(placeId)`.

### §5. ESSearchService — 자동완성 구현

```
autocomplete(query, limit):
  1. 질의 정규화(NFC, 소문자, 공백 단일화) — analyzer가 동일 처리하므로 클라이언트 측은 trim만.
  2. ES match_phrase_prefix 또는 multi_match(tokens + ngram_tokens, type=bool_prefix) 쿼리.
  3. 결과 hits에서 place_id 추출.
  4. place_id 기준 distinct + weight 기준 정렬 (같은 place_id가 여러 토큰으로 매칭되더라도 한 줄로).
  5. 상위 limit개를 PlaceSuggestion DTO로 반환.

findById(placeId):
  - ES가 아닌 PlaceRepository(JPA)에서 단일 조회. parent·entrances 요약 동봉.
  - ES는 검색용이고 상세 조회는 RDB가 진실의 원천.
```

### §6. 전체 재색인

운영 중 색인이 깨지거나 토큰 규칙이 바뀌었을 때를 대비해 전체 재색인 기능을 노출한다. 트리거(엔드포인트)는 [API.md](API.md)의 관리자 API에서 정의되며, 본 영역은 다음 메서드만 제공한다.

```java
class PlaceIndexer {
    void reindexAll(); // 전체 Place를 순회하며 색인. 비용이 크므로 운영용.
}
```

## 검증 (Verification)

### 단위 테스트
- `TokenGeneratorTest`:
  - `Place(공학관 501호)` + aliases(`T동`,`T`) → 토큰에 `T501`, `공학관 501호`, `T동 501호` 등이 모두 포함.
  - `Place(공학관, kind=BUILDING)` + aliases → `공학관`, `T동`, `T`만 (호실 토큰 없음).

### 통합 테스트 (Testcontainers, ES 컨테이너 사용)
- `SearchIntegrationTest`:
  - 시드 데이터 적재 후 `/api/search/autocomplete?q=T`(엔드포인트는 [API.md](API.md)에 정의) 호출 → "공학관 501호", "공학관 401호" 등이 응답에 포함되고, 같은 placeId의 토큰이 중복으로 나타나지 않는지(distinct).
  - 한글 prefix(`q=공학`) 호출 → 건물·강의실이 모두 후보로 나타나는지.
- `IndexerTransactionTest`:
  - PlaceService가 트랜잭션 안에서 Place를 저장하고 롤백 → ES에는 색인되지 않음.
  - 정상 커밋 → 색인 반영 후 즉시 `SearchService.autocomplete`로 검색 가능.

### 수동 검증
- `curl "http://localhost:8080/api/search/autocomplete?q=공학"` → JSON suggestions에 공학관 등 후보 노출.

## 참조 (References)

- HTTP 계약: [API.md](API.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 설계 배경(왜 ES + 인터페이스인가): [../DRAFT.md](../DRAFT.md) §4
