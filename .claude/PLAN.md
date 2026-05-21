# PLAN.md — 교내 시설 길찾기 시스템 구현 계획

## Context

본 계획은 [DRAFT.md](DRAFT.md)의 설계 초안을 바탕으로 사용자의 결정사항을 반영하여 확정된 구현 계획이다. 현재 백엔드는 Spring Boot 4.0.6 / Java 21 환경의 빈 프로젝트(`MapApplication.java`만 존재) 상태이며, 다음 핵심 차이점을 DRAFT와 비교해 반영했다.

- **장소 모델 변경**: `Place.entranceNodeId`(1:1) → `PlaceEntrance` 조인 테이블(1:N). 하나의 장소가 정문/후문/연결통로 등 여러 출입 노드를 가질 수 있다.
- **Building 엔티티 통합**: 별도 `Building` 테이블 폐기. `Place.kind = BUILDING | ROOM | FACILITY`로 통합하고 `parent_place_id`로 강의실↔건물 관계 표현. 별칭은 `PlaceAlias` 단일 테이블.
- **검색 모드 추가**: `SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE` 세 모드(단일 선택). ACCESSIBLE(휠체어) 모드는 본 프로젝트에서 다루지 않음.
- **검색엔진**: Elasticsearch 채택. 단, `SearchService` 인터페이스를 두어 구현체 교체 가능 구조.
- **회전 지시 규칙**: 실외 경로에서만 회전 step 생성, 실내 회전은 지시에서 제외.

목적: DRAFT가 정의한 검색·길찾기 도메인을 구현 가능한 코드 단위로 분해하고, 진행 순서·파일 구조·API 계약·검증 방법을 확정한다.

---

## 1. 기술 스택 (확정)

| 영역 | 선택 | 비고 |
|------|------|------|
| 프레임워크 | Spring Boot 4.0.6 / Java 21 | 현 build.gradle 유지 |
| ORM | Spring Data JPA + Hibernate | `@JdbcTypeCode(SqlTypes.JSON)`으로 JSONB 매핑 |
| DB | PostgreSQL | JSONB 컬럼 사용 |
| 마이그레이션 | Flyway | `src/main/resources/db/migration/` |
| 좌표계 | `double lat/lng` (PostGIS 미사용) | Haversine으로 거리 계산 |
| 검색엔진 | Elasticsearch | `SearchService` 인터페이스 + ES 구현체 |
| 그래프 | 기동 시 인메모리 인접 리스트 적재 | 데이터 변경 시 갱신 |
| 인증 | **없음 (1차 프로토타입)** | 운영 전 반드시 추가 |
| 로컬 환경 | docker-compose (PG + ES) | 프로젝트 루트 `docker-compose.yml` |

### 1.1 build.gradle 추가 의존성

```gradle
implementation 'org.springframework.boot:spring-boot-starter-data-jpa'
implementation 'org.springframework.boot:spring-boot-starter-data-elasticsearch'
implementation 'org.springframework.boot:spring-boot-starter-validation'
implementation 'org.postgresql:postgresql'
implementation 'org.flywaydb:flyway-core'
implementation 'org.flywaydb:flyway-database-postgresql'
testImplementation 'org.testcontainers:postgresql'
testImplementation 'org.testcontainers:elasticsearch'
testImplementation 'org.testcontainers:junit-jupiter'
```

---

## 2. 패키지 구조 (확정)

```
com.honggwart.map
├── MapApplication.java
├── config/
│   ├── ElasticsearchConfig.java
│   └── JpaConfig.java
├── domain/
│   ├── place/             # Place, PlaceAlias, PlaceEntrance, PlaceKind
│   ├── graph/             # Node, Edge, NodeType, EdgeType
│   └── common/            # 공통 enum, 값 객체
├── search/
│   ├── api/               # SearchController, DTO
│   ├── service/           # SearchService(인터페이스), ESSearchService
│   ├── indexer/           # PlaceIndexer (트랜잭션 이벤트 리스너)
│   └── es/                # ES 도큐먼트, repository
├── routing/
│   ├── api/               # RouteController, DTO
│   ├── service/           # RouteService, RoutingMode
│   ├── graph/             # GraphRegistry(인메모리 그래프), GraphLoader
│   ├── algorithm/         # Dijkstra, WeightPolicy
│   └── instruction/       # StepExtractor, BearingCalculator
└── admin/
    └── api/               # AdminController (CRUD)
```

---

## 3. 데이터 모델 (확정)

### 3.1 Place / PlaceAlias / PlaceEntrance

```sql
-- Place: 검색·길찾기의 단위. 건물·강의실·시설을 모두 표현
CREATE TABLE place (
  id              BIGSERIAL PRIMARY KEY,
  kind            VARCHAR(16) NOT NULL,        -- BUILDING | ROOM | FACILITY
  name            VARCHAR(200) NOT NULL,        -- 정규 표시명
  display_name    VARCHAR(200) NOT NULL,        -- "공학관 501호" 등 파생 가능
  parent_place_id BIGINT NULL REFERENCES place(id),  -- ROOM이면 BUILDING을 가리킴
  floor           INTEGER NULL,                 -- ROOM/FACILITY의 층(실외=null)
  room_number     VARCHAR(20) NULL,             -- "501"
  category        VARCHAR(32) NULL,             -- OFFICE | LECTURE_HALL | RESTAURANT ...
  properties      JSONB NOT NULL DEFAULT '{}',
  created_at      TIMESTAMP NOT NULL DEFAULT now(),
  updated_at      TIMESTAMP NOT NULL DEFAULT now()
);

-- PlaceAlias: 건물 별칭(T동, 공학관, T)과 장소 별칭(전자공학과 사무실 등)을 모두 수용
CREATE TABLE place_alias (
  id        BIGSERIAL PRIMARY KEY,
  place_id  BIGINT NOT NULL REFERENCES place(id) ON DELETE CASCADE,
  alias     VARCHAR(200) NOT NULL,
  UNIQUE(place_id, alias)
);
CREATE INDEX idx_place_alias_place ON place_alias(place_id);

-- PlaceEntrance: 하나의 Place가 가지는 여러 출입 노드
CREATE TABLE place_entrance (
  id         BIGSERIAL PRIMARY KEY,
  place_id   BIGINT NOT NULL REFERENCES place(id) ON DELETE CASCADE,
  node_id    BIGINT NOT NULL REFERENCES node(id),
  label      VARCHAR(50) NOT NULL,        -- "정문", "후문", "3층 연결통로" 등
  is_primary BOOLEAN NOT NULL DEFAULT false,
  UNIQUE(place_id, node_id)
);
CREATE INDEX idx_place_entrance_place ON place_entrance(place_id);
```

`Place.kind = BUILDING`인 경우 `floor`, `room_number`는 NULL이며, `display_name`은 `name`과 동일. `Place.kind = ROOM`인 경우 `parent_place_id`로 소속 건물을 가리키고, `display_name`은 `"{parent.name} {room_number}호"`로 파생한다.

### 3.2 Node / Edge

```sql
CREATE TABLE node (
  id          BIGSERIAL PRIMARY KEY,
  lat         DOUBLE PRECISION NOT NULL,
  lng         DOUBLE PRECISION NOT NULL,
  floor       INTEGER NOT NULL DEFAULT 0,         -- 실외=0
  place_id    BIGINT NULL REFERENCES place(id),    -- 노드가 특정 Place에 종속될 때(건물 내부)
  is_indoor   BOOLEAN NOT NULL,
  node_type   VARCHAR(20) NOT NULL,                -- WAYPOINT|JUNCTION|ENTRANCE|VERTICAL_LINK|POI
  properties  JSONB NOT NULL DEFAULT '{}'          -- isStair/isElevator/landmark 등
);
CREATE INDEX idx_node_place ON node(place_id);
CREATE INDEX idx_node_floor_indoor ON node(floor, is_indoor);

CREATE TABLE edge (
  id            BIGSERIAL PRIMARY KEY,
  from_node_id  BIGINT NOT NULL REFERENCES node(id),
  to_node_id    BIGINT NOT NULL REFERENCES node(id),
  weight        DOUBLE PRECISION NOT NULL,         -- 미터 기반
  edge_type     VARCHAR(20) NOT NULL,              -- CORRIDOR|OUTDOOR_PATH|STAIR|ELEVATOR|DOOR|RAMP
  bidirectional BOOLEAN NOT NULL DEFAULT true,
  properties    JSONB NOT NULL DEFAULT '{}'        -- transport=STAIR|ELEVATOR|ESCALATOR 등
);
CREATE INDEX idx_edge_from ON edge(from_node_id);
CREATE INDEX idx_edge_to   ON edge(to_node_id);
```

### 3.3 NodeType / EdgeType enum (확정)

- **NodeType**: `WAYPOINT`, `JUNCTION`, `ENTRANCE`, `VERTICAL_LINK`, `POI` (5개 고정)
  - 세부 속성(`isStair`, `isElevator`, `isEntrance`, `landmark`, `accessibility`)은 `properties` JSONB
- **EdgeType**: `CORRIDOR`, `OUTDOOR_PATH`, `STAIR`, `ELEVATOR`, `DOOR`, `RAMP`

### 3.4 층 간 이동 모델링

계단/엘리베이터는 **층마다 VERTICAL_LINK 노드 하나씩** 두고, 그들을 STAIR 또는 ELEVATOR edge로 연결한다.

```
Node(id=701, floor=1, type=VERTICAL_LINK)
Node(id=702, floor=2, type=VERTICAL_LINK)
Node(id=703, floor=3, type=VERTICAL_LINK)

Edge(701→702, type=STAIR,    weight=4.5)
Edge(702→703, type=STAIR,    weight=4.5)
Edge(701→703, type=ELEVATOR, weight=8.0, bidirectional=true)
```

엘리베이터는 여러 층을 직접 잇는 edge로 모델링하며, 노드는 같은 위치(VERTICAL_LINK)를 공유한다.

---

## 4. 검색 (자동완성)

### 4.1 SearchService 인터페이스

```java
public interface SearchService {
    List<PlaceSuggestion> autocomplete(String query, int limit);
    Optional<PlaceDetail> findById(long placeId);
}
```

- 구현체: `ESSearchService` (1차 유일 구현)
- DI로 교체 가능. 향후 InMemoryTrieSearchService 등을 추가할 수 있도록 빈 등록.

### 4.2 Elasticsearch 색인 설계

인덱스: `places`

```json
{
  "place_id": 101,
  "kind": "ROOM",
  "display_name": "공학관 501호",
  "tokens": ["공학관 501호", "T동 501호", "T501", "전자공학과 사무실", ...],
  "ngram_tokens": ["...prefix용..."],
  "category": "OFFICE",
  "weight": 1.0
}
```

- 한글 분석기: `nori` (Elasticsearch nori plugin) 또는 standard + ngram.
- `tokens` 필드는 DRAFT 4.3절의 토큰 생성 규칙(건물별칭 × 호실 × 변형)을 색인 시점에 미리 펼친 것.
- prefix 자동완성은 `edge_ngram` analyzer로 처리.
- 동의어 처리는 색인 시점 토큰 확장에 의존(ES의 synonym filter 사용 안 함, 일관성 유지).

### 4.3 색인 동기화 — 트랜잭션 커밋 후 동기 이벤트

`PlaceIndexer`가 `@TransactionalEventListener(phase = AFTER_COMMIT)`로 구독.

1. `PlaceService`에서 Place/Alias 저장 직후 `PlacePersistedEvent` 발행.
2. 이벤트 리스너가 Place와 모든 별칭·부모 정보를 조회.
3. 토큰 생성 규칙 적용 후 `IndexRequest`로 ES에 upsert.
4. 동기 실행이므로 트랜잭션 호출자가 결과를 기다림. 실패 시 후속 정책(재시도/로그)은 1차에서는 로그만 남기고 알림 처리는 보류.

### 4.4 검색 API

```
GET /api/search/autocomplete?q=T&limit=10
→ 200
{
  "suggestions": [
    { "placeId": 101, "displayName": "공학관 501호", "kind": "ROOM", "category": "OFFICE" },
    { "placeId": 1,   "displayName": "공학관",       "kind": "BUILDING" }
  ]
}

GET /api/places/{placeId}
→ 200 단일 레코드 상세 (kind, parent, entrances 요약 포함)
```

- 정규화: 응답 단위는 `place_id`. ES 쿼리 후 `place_id` 중복 제거하고 weight 순 정렬.
- 입력 정규화(NFC, 소문자화, 공백 단일화)는 ES analyzer 설정에서 처리.

---

## 5. 길찾기

### 5.1 모드 (단일 선택)

```
GET /api/route?fromPlaceId={id}&toPlaceId={id}&mode=SHORTEST
GET /api/route?fromPlaceId={id}&toPlaceId={id}&mode=INDOOR_PREFERRED
GET /api/route?fromPlaceId={id}&toPlaceId={id}&mode=STAIR_AVOIDANCE
```

```java
public enum RoutingMode { SHORTEST, INDOOR_PREFERRED, STAIR_AVOIDANCE }
```

### 5.2 가중치 정책

기본은 거리(미터). `WeightPolicy`가 mode에 따라 edge 별 배수를 결정.

| edge_type | SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE |
|-----------|----------|------------------|-----------------|
| CORRIDOR     | ×1.0  | ×1.0  | ×1.0  |
| OUTDOOR_PATH | ×1.0  | **×5.0** | ×1.0  |
| STAIR        | ×1.2  | ×1.2  | **×8.0** |
| ELEVATOR     | ×1.0  | ×1.0  | ×0.8  |
| DOOR         | ×1.0  | ×1.0  | ×1.0  |
| RAMP         | ×1.0  | ×1.0  | ×0.9  |

- 초기값이며, 시드 데이터로 검증 후 튜닝.

### 5.3 다중 입구 자동 선택

- 출발 Place의 모든 `PlaceEntrance.node_id` 집합을 S, 도착 Place의 집합을 T라 한다.
- **Multi-source Multi-target Dijkstra**: 가상 시작 노드 `s*`에서 S의 모든 노드로 weight=0 edge를 추가, T의 모든 노드에서 가상 종료 노드 `t*`로 weight=0 edge를 추가한 뒤 단일 Dijkstra 실행. 결과 경로에서 가상 노드 양 끝을 잘라낸다.
- 응답에 사용된 실제 출발/도착 입구의 `label`("정문", "후문" 등)을 포함.

### 5.4 인메모리 그래프

- `GraphRegistry`가 기동 시 `Node`/`Edge` 전체를 인접 리스트로 적재.
- 관리자 API(`POST/PUT/DELETE`)에서 노드·간선 변경 시 트랜잭션 커밋 후 이벤트로 `GraphRegistry.reload()` 호출.
- 단순화를 위해 변경 시 전체 재빌드(캠퍼스 규모에선 ms~수십 ms).

### 5.5 지시(step) 추출 규칙

DRAFT 5.4를 따르되, **실내 회전 무시 규칙**을 추가한다.

- **회전 임계값**: ε=20° (이하 직진), τ=45° (이상 회전)
- **실내 회전 무시**: 회전 발생 노드의 `is_indoor=true`이면 회전 step 생성하지 않음
- **항상 step을 생성하는 이벤트**:
  - `DEPART` (시작)
  - `ENTER_BUILDING` / `EXIT_BUILDING` (`is_indoor` 변화)
  - `FLOOR_CHANGE` (floor 변화)
  - `ARRIVE` (도착)
- **실외에서만 생성**: `TURN_LEFT`, `TURN_RIGHT`

`BearingCalculator`는 Haversine 기반 방위각 계산. 좌표계가 단순 lat/lng이므로 위도에 따른 보정을 포함.

### 5.6 응답 계약

```jsonc
GET /api/route?fromPlaceId=101&toPlaceId=250&mode=INDOOR_PREFERRED
→ 200
{
  "summary": {
    "distanceMeters": 320.5,
    "estimatedSeconds": 280,
    "floorChanges": 1,
    "mode": "INDOOR_PREFERRED"
  },
  "from": { "placeId": 101, "entranceLabel": "정문", "nodeId": 551 },
  "to":   { "placeId": 250, "entranceLabel": "후문", "nodeId": 902 },
  "polyline": [
    { "lat": 37.0001, "lng": 127.0001, "floor": 1, "indoor": false }
  ],
  "steps": [
    { "type": "DEPART", "instruction": "공학관 정문에서 출발합니다", "polylineRange": [0, 0] },
    { "type": "TURN_LEFT", "instruction": "좌회전 후 직진하세요", "polylineRange": [0, 12] },
    { "type": "ENTER_BUILDING", "instruction": "공학관 안으로 들어가세요", "polylineRange": [12, 13] },
    { "type": "FLOOR_CHANGE", "instruction": "엘리베이터로 5층까지 올라가세요",
      "meta": { "fromFloor": 1, "toFloor": 5, "transport": "ELEVATOR" },
      "polylineRange": [13, 14] },
    { "type": "ARRIVE", "instruction": "공학관 501호에 도착했습니다", "polylineRange": [14, 14] }
  ]
}
```

`StepType` enum: `DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | ARRIVE`.

---

## 6. 관리자 API (1차: 인증 없음)

`/api/admin/**` 하위. 1차는 인증 없이 노출.

```
POST   /api/admin/places                # Place 생성
PUT    /api/admin/places/{id}
DELETE /api/admin/places/{id}
POST   /api/admin/places/{id}/aliases
DELETE /api/admin/places/{id}/aliases/{aliasId}
POST   /api/admin/places/{id}/entrances # PlaceEntrance 등록
DELETE /api/admin/places/{id}/entrances/{entranceId}

POST   /api/admin/nodes
PUT    /api/admin/nodes/{id}
DELETE /api/admin/nodes/{id}
POST   /api/admin/edges
PUT    /api/admin/edges/{id}
DELETE /api/admin/edges/{id}

POST   /api/admin/graph/reload          # GraphRegistry 수동 재빌드
POST   /api/admin/index/reindex         # ES 전체 재색인 (운영용)
```

**경고**: 인증 없음 상태는 1차 프로토타입 한정. 운영 전 Spring Security 도입 필수.

---

## 7. docker-compose.yml (개발 환경)

프로젝트 루트(또는 `Backend/`) 에 다음 형태로 배치:

```yaml
services:
  postgres:
    image: postgres:16
    environment:
      POSTGRES_DB: honggwart
      POSTGRES_USER: honggwart
      POSTGRES_PASSWORD: honggwart
    ports: ["5432:5432"]
  elasticsearch:
    image: docker.elastic.co/elasticsearch/elasticsearch:8.13.0
    environment:
      discovery.type: single-node
      xpack.security.enabled: "false"
    ports: ["9200:9200"]
```

`application.yml`에 위 좌표 기준 datasource·ES URI 설정.

---

## 8. 구현 순서 (마일스톤)

1. **인프라** — build.gradle 의존성 추가, docker-compose.yml, application.yml 갱신, Flyway 첫 마이그레이션.
2. **도메인 모델** — Place/PlaceAlias/PlaceEntrance/Node/Edge 엔티티 및 JPA repository. JSONB 매핑 검증.
3. **시드 데이터** — 작은 캠퍼스 그래프(건물 2~3개, 강의실 5개, 노드 ~30개, 간선 ~50개)와 PlaceEntrance 다중 입구 케이스 포함. Flyway `V2__seed.sql` 또는 `CommandLineRunner`.
4. **GraphRegistry + Dijkstra** — 인메모리 적재, 단일 출발/도착 Dijkstra, 노드열 출력 단위 테스트.
5. **다중 입구 Dijkstra** — 가상 노드 기법으로 multi-source/multi-target 확장. 실제 사용 입구 식별 로직.
6. **WeightPolicy + 모드** — SHORTEST/INDOOR_PREFERRED/STAIR_AVOIDANCE 가중치 배수 적용. 모드별 결과 차이 단위 테스트.
7. **StepExtractor** — Bearing 계산, ε/τ 임계값, 실내 회전 무시 규칙 적용. step 결과 단위 테스트.
8. **Route API** — RouteController, DTO 직렬화, polyline+steps 응답 조립.
9. **SearchService(ES)** — 인덱스 생성 스크립트, 토큰 생성 규칙, `ESSearchService` 구현, 자동완성 API.
10. **PlaceIndexer** — 트랜잭션 커밋 후 동기 색인 이벤트 리스너.
11. **관리자 API** — Place/Node/Edge CRUD, `graph/reload`, `index/reindex` 엔드포인트.
12. **통합 테스트** — Testcontainers로 PG+ES 띄우고 검색→길찾기 end-to-end.

---

## 9. 핵심 변경·신규 파일

| 경로 | 역할 |
|------|------|
| [build.gradle](build.gradle) | 의존성 추가 |
| [src/main/resources/application.yml](src/main/resources/application.yml) | datasource·ES·flyway 설정 |
| `docker-compose.yml` (신규) | 로컬 PG+ES |
| `src/main/resources/db/migration/V1__init.sql` (신규) | 도메인 스키마 |
| `src/main/resources/db/migration/V2__seed.sql` (신규) | 시드 데이터 |
| `src/main/java/com/honggwart/map/domain/place/*` (신규) | Place·PlaceAlias·PlaceEntrance |
| `src/main/java/com/honggwart/map/domain/graph/*` (신규) | Node·Edge·enum |
| `src/main/java/com/honggwart/map/routing/algorithm/Dijkstra.java` (신규) | 우선순위 큐 기반 |
| `src/main/java/com/honggwart/map/routing/algorithm/WeightPolicy.java` (신규) | 모드별 배수 |
| `src/main/java/com/honggwart/map/routing/instruction/StepExtractor.java` (신규) | 지시 추출 |
| `src/main/java/com/honggwart/map/routing/instruction/BearingCalculator.java` (신규) | 방위각 계산 |
| `src/main/java/com/honggwart/map/routing/graph/GraphRegistry.java` (신규) | 인메모리 그래프 |
| `src/main/java/com/honggwart/map/search/service/SearchService.java` (신규) | 인터페이스 |
| `src/main/java/com/honggwart/map/search/service/ESSearchService.java` (신규) | 구현 |
| `src/main/java/com/honggwart/map/search/indexer/PlaceIndexer.java` (신규) | 이벤트 리스너 |
| `src/main/java/com/honggwart/map/admin/api/AdminController.java` (신규) | CRUD |

---

## 10. 검증 (Verification)

### 10.1 단위 테스트
- `DijkstraTest`: 손으로 만든 작은 그래프에서 최단 경로 정확성.
- `WeightPolicyTest`: 동일 그래프에서 3가지 모드가 서로 다른 경로를 선택하는지.
- `StepExtractorTest`:
  - 직선 경로 → DEPART, ARRIVE 둘만.
  - 실외 좌회전 1회 → TURN_LEFT 1개.
  - 실내 좌회전 1회 → TURN_LEFT 미생성(실내 회전 무시).
  - 1층→5층 엘리베이터 → FLOOR_CHANGE.transport=ELEVATOR.
  - 곡선(완만한 5개 노드) → 회전 step 0개, polylineRange로 흡수.

### 10.2 통합 테스트 (Testcontainers)
- `RouteIntegrationTest`: PG + ES 컨테이너 기동 → 시드 데이터 → `/api/route` 호출 → polyline·steps 검증.
- `SearchIntegrationTest`: `/api/search/autocomplete?q=T` → "공학관 501호", "공학관 401호" 등이 단일 placeId로 집계되어 반환.
- `MultiEntranceTest`: 공학관(정문/후문/3층 연결통로) → T501호 라우팅 시 항상 최단 입구 조합이 선택되는지, 응답의 `from.entranceLabel`이 그 입구인지.

### 10.3 수동 검증
- `docker-compose up` 후 `./gradlew bootRun`.
- `curl "http://localhost:8080/api/search/autocomplete?q=공학"` → 후보 목록.
- `curl "http://localhost:8080/api/route?fromPlaceId=1&toPlaceId=2&mode=INDOOR_PREFERRED"` → 실내 위주 경로.
- 같은 출발/도착으로 `mode=SHORTEST`, `mode=STAIR_AVOIDANCE`를 호출해 `summary.distanceMeters`와 `floorChanges`가 모드에 맞게 달라지는지 확인.

---

## 11. 보류 / 후속 항목

- 사용자 인증(Spring Security + JWT) — 운영 전 필수.
- 초성 검색(`ㄱㅎㄱ` → `공학관`).
- 다국어(영문 명칭).
- 오타 보정(fuzzy), 형태소 분석 — ES analyzer 확장 검토.
- 곡선이 급한 경우의 슬라이딩 윈도우 회전 감지(5.5절 개선안).
- 관리자 GUI(편집 화면, 지도 위 노드 찍기).
- 가중치 정책 튜닝(실데이터 기반).
- 실시간 위치/재탐색(현 설계 범위 밖, 변경 없음).
