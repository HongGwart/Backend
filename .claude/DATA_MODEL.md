# DATA_MODEL.md — 도메인 데이터 모델

## 목표 (Goal)

`Place`·`PlaceAlias`·`PlaceEntrance`·`Node`·`Edge` 다섯 핵심 엔티티의 DB 스키마와 JPA 매핑을 정의하고, 초기 시드 데이터로 검색·라우팅 개발이 가능한 작은 캠퍼스 그래프를 구축한다. JSONB 컬럼은 동적 속성 확장을 위한 단일 매핑 전략(`@JdbcTypeCode(SqlTypes.JSON)`)으로 일관되게 처리한다.

## 선행조건 (Prerequisites)

- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: PostgreSQL 컨테이너 기동, JPA·Flyway 의존성, application.yml datasource 설정.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/resources/db/migration/V1__init.sql` | 신규 | 본 문서 §1·§2의 DDL |
| `../src/main/resources/db/migration/V2__seed.sql` | 신규 | §4 시드 데이터 |
| `../src/main/java/com/honggwart/map/domain/place/Place.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/place/PlaceAlias.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/place/PlaceEntrance.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/place/PlaceKind.java` | 신규 | enum: BUILDING / ROOM / FACILITY |
| `../src/main/java/com/honggwart/map/domain/place/PlaceRepository.java` | 신규 | Spring Data JPA |
| `../src/main/java/com/honggwart/map/domain/graph/Node.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/graph/Edge.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/graph/NodeType.java` | 신규 | enum |
| `../src/main/java/com/honggwart/map/domain/graph/EdgeType.java` | 신규 | enum |
| `../src/main/java/com/honggwart/map/domain/graph/NodeRepository.java` | 신규 | Spring Data JPA |
| `../src/main/java/com/honggwart/map/domain/graph/EdgeRepository.java` | 신규 | Spring Data JPA |

## 구현 (Implementation)

### §1. Place / PlaceAlias / PlaceEntrance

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

규칙:
- `Place.kind = BUILDING`인 경우 `floor`, `room_number`는 NULL이며, `display_name`은 `name`과 동일.
- `Place.kind = ROOM`인 경우 `parent_place_id`로 소속 건물을 가리키고, `display_name`은 `"{parent.name} {room_number}호"`로 파생한다.
- `Place.kind = FACILITY`는 실외 시설(식당·광장 등)이거나 건물 부속 시설. `parent_place_id`는 선택적이고 `floor`도 선택적.

### §2. Node / Edge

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
  edge_type     VARCHAR(20) NOT NULL,              -- CORRIDOR|OUTDOOR_PATH|STAIR|ELEVATOR|DOOR
  bidirectional BOOLEAN NOT NULL DEFAULT true,
  properties    JSONB NOT NULL DEFAULT '{}'        -- roadName/corridorName/crosswalk 등 (transport는 edge_type에서 도출)
);
CREATE INDEX idx_edge_from ON edge(from_node_id);
CREATE INDEX idx_edge_to   ON edge(to_node_id);
```

### §3. enum (확정)

- **`PlaceKind`**: `BUILDING`, `ROOM`, `FACILITY`
- **`NodeType`** (5개 고정): `WAYPOINT`, `JUNCTION`, `ENTRANCE`, `VERTICAL_LINK`, `POI`
  - 세부 속성(`isStair`, `isElevator`, `isEntrance`, `landmark`, `accessibility` 등)은 `properties` JSONB로 표현.
- **`EdgeType`**: `CORRIDOR`, `OUTDOOR_PATH`, `STAIR`, `ELEVATOR`, `DOOR`

### §3.1 층 간 이동 모델링

계단/엘리베이터는 **층마다 VERTICAL_LINK 노드 하나씩** 두고, 그들을 STAIR 또는 ELEVATOR edge로 연결한다.

```
Node(id=701, floor=1, type=VERTICAL_LINK)
Node(id=702, floor=2, type=VERTICAL_LINK)
Node(id=703, floor=3, type=VERTICAL_LINK)

Edge(701→702, type=STAIR,    weight=4.5)
Edge(702→703, type=STAIR,    weight=4.5)
Edge(701→703, type=ELEVATOR, weight=8.0, bidirectional=true)
```

엘리베이터는 여러 층을 직접 잇는 edge로 모델링하며, 같은 위치의 VERTICAL_LINK 노드는 계단·엘리베이터가 공유한다.

### §3.2 JPA 매핑 규칙

- `properties` JSONB 필드는 Hibernate 6의 `@JdbcTypeCode(SqlTypes.JSON)`로 매핑한다.
- `@Entity`마다 `equals`/`hashCode`는 id 기반(영속화 후) 또는 Lombok `@EqualsAndHashCode(of = "id")`.
- 양방향 연관은 지연 로딩(`fetch = LAZY`)을 기본으로 한다. PlaceEntrance는 `Place → List<PlaceEntrance>`만 두고, 노드 ↔ 엔트런스 역방향은 두지 않는다(라우팅 서비스가 직접 조회).
- enum 컬럼은 `@Enumerated(EnumType.STRING)`.

### §4. 시드 데이터 (V2__seed.sql)

작은 캠퍼스 모델로 다음 규모를 시드한다.

- 건물 2~3개 (예: "공학관"/T동, "본관")
- 강의실 5개 (각 건물 소속)
- 외부 시설 1개 (예: "중앙광장 식당")
- 노드 ~30개 (건물 내·외부 노드, VERTICAL_LINK 포함)
- 간선 ~50개 (CORRIDOR, OUTDOOR_PATH, STAIR, ELEVATOR, DOOR)

**다중 입구 케이스**: 공학관 Place가 다음 PlaceEntrance를 갖도록 시드한다.
- (label="정문",        is_primary=true)
- (label="후문",        is_primary=false)
- (label="3층 연결통로", is_primary=false)

별칭 시드: 공학관 Place에 PlaceAlias로 `"공학관"`, `"T동"`, `"T"`, `"공학"` 등. 강의실(T501)에는 `"전자공학과 사무실"` 같은 장소 별칭.

좌표는 임의의 캠퍼스 영역(예: 위도 37.00~37.001, 경도 127.00~127.001) 안에서 일관되게 배치하여 Haversine 거리 계산이 의미를 갖도록 한다.

## 검증 (Verification)

### 단위 테스트
- `PlacePersistenceTest` (`@DataJpaTest`):
  - Place + PlaceAlias 2개 + PlaceEntrance 3개를 cascade로 저장하고 재조회.
  - `Place.kind`에 따른 nullable 컬럼이 의도대로 NULL로 저장되는지.
  - JSONB `properties`에 임의 키-값을 저장하고 그대로 읽히는지.
- `GraphPersistenceTest`:
  - Node·Edge 저장 후 `EdgeRepository.findAllByFromNodeId` 조회.
  - VERTICAL_LINK 노드 3층 체인 + ELEVATOR edge 1개 시나리오 검증.

### 통합 검증
- `./gradlew bootRun` 기동 후 PSQL로 시드 데이터 카운트 확인:
  ```sql
  SELECT
    (SELECT count(*) FROM place) AS places,
    (SELECT count(*) FROM place_entrance) AS entrances,
    (SELECT count(*) FROM node) AS nodes,
    (SELECT count(*) FROM edge) AS edges;
  ```
  기대치: places ≥ 8, entrances ≥ 5 (공학관 3 + 다른 건물 2 이상), nodes ≈ 30, edges ≈ 50.

## 참조 (References)

- 인프라 설정: [INFRASTRUCTURE.md](INFRASTRUCTURE.md)
- 그래프 사용처: [ROUTING.md](ROUTING.md)
- 검색 색인 매핑 원천: [SEARCH.md](SEARCH.md)
- 도메인 의사결정 배경: [../DRAFT.md](../DRAFT.md) §2~§5
