# DATA_MODEL.md — 도메인 데이터 모델

> 현행 장소 모델: 아래 초기 Node 중심 설계 이후 V9에서 논리적 장소(`place`, `place_node`)가 도입되었다. V10부터 ROOM의 대표 층과 각 출입구의 실제 층을 구분하여 복층 호실을 지원한다. 현행 스키마·무결성·API는 [복층 호실 모델](../docs/MULTIFLOOR_ROOMS.md), [장소 API](../docs/PLACE_MODEL_API.md)를 따른다. 아래의 Place 폐기 기록은 초기 설계의 이력이다.

## 목표 (Goal)

`Node`·`NodeAlias`·`Edge`·`Facility` 네 핵심 엔티티의 DB 스키마와 JPA 매핑을 정의하고, 초기 시드 데이터로 검색·라우팅 개발이 가능한 작은 캠퍼스 그래프를 구축한다. **`Node`가 검색과 라우팅의 단일 단위**이며, 포함 관계는 노드 자기참조로, 편의시설은 노드를 참조하는 속성 테이블로 표현한다. JSONB 컬럼은 동적 속성 확장을 위한 단일 매핑 전략(`@JdbcTypeCode(SqlTypes.JSON)`)으로 일관되게 처리한다.

## 선행조건 (Prerequisites)

- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: PostgreSQL 컨테이너 기동, JPA·Flyway 의존성, application.yml datasource 설정.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/resources/db/migration/V1__init.sql` | 신규 | 본 문서 §1·§2의 DDL |
| `../src/main/resources/db/migration/V2__seed.sql` | 신규 | §4 시드 데이터 |
| `../src/main/java/com/honggwart/map/domain/node/Node.java` | 신규 | JPA 엔티티 (검색·라우팅의 단일 단위) |
| `../src/main/java/com/honggwart/map/domain/node/NodeAlias.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/node/NodeType.java` | 신규 | enum |
| `../src/main/java/com/honggwart/map/domain/node/NodeRepository.java` | 신규 | Spring Data JPA |
| `../src/main/java/com/honggwart/map/domain/node/NodeAliasRepository.java` | 신규 | Spring Data JPA |
| `../src/main/java/com/honggwart/map/domain/graph/Edge.java` | 신규 | JPA 엔티티 |
| `../src/main/java/com/honggwart/map/domain/graph/EdgeType.java` | 신규 | enum |
| `../src/main/java/com/honggwart/map/domain/graph/EdgeRepository.java` | 신규 | Spring Data JPA |
| `../src/main/java/com/honggwart/map/domain/facility/Facility.java` | 신규 | JPA 엔티티 (노드 부속 속성) |
| `../src/main/java/com/honggwart/map/domain/facility/FacilityCategory.java` | 신규 | enum (값 집합 미확정 — §3 참조) |
| `../src/main/java/com/honggwart/map/domain/facility/FacilityRepository.java` | 신규 | Spring Data JPA |

## 구현 (Implementation)

### §1. Node / NodeAlias

```sql
-- Node: 검색·길찾기의 단일 단위. 그래프의 점이자 사용자가 검색하는 대상
CREATE TABLE node (
  id             BIGSERIAL PRIMARY KEY,
  name           VARCHAR(200) NULL,                -- 검색 대상 노드의 정규명. WAYPOINT/JUNCTION은 NULL
  display_name   VARCHAR(200) NULL,                -- "공학관 501호" 등 파생 표시명
  lat            DOUBLE PRECISION NOT NULL,
  lng            DOUBLE PRECISION NOT NULL,
  floor          INTEGER NOT NULL DEFAULT 0,       -- 실외=0
  parent_node_id BIGINT NULL REFERENCES node(id),  -- 상징 노드 포함 관계 (T동 ⊃ 정문·T501…)
  node_type      VARCHAR(20) NOT NULL,             -- WAYPOINT|JUNCTION|ENTRANCE|VERTICAL_LINK|POI|SYMBOLIC
  searchable     BOOLEAN NOT NULL DEFAULT false,   -- ES 색인 대상 여부
  room_number    VARCHAR(20) NULL,                 -- "501"
  properties     JSONB NOT NULL DEFAULT '{}',      -- isPrimary/landmark/accessibility 등
  created_at     TIMESTAMP NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_node_parent ON node(parent_node_id);
CREATE INDEX idx_node_floor  ON node(floor);
CREATE INDEX idx_node_searchable ON node(searchable) WHERE searchable;

-- NodeAlias: 상징 노드 별칭(T동, 공학관, T)과 개별 노드 별칭(전자공학과 사무실 등)을 모두 수용
CREATE TABLE node_alias (
  id      BIGSERIAL PRIMARY KEY,
  node_id BIGINT NOT NULL REFERENCES node(id) ON DELETE CASCADE,
  alias   VARCHAR(200) NOT NULL,
  UNIQUE(node_id, alias)
);
CREATE INDEX idx_node_alias_node ON node_alias(node_id);
```

규칙:
- **`node_type = SYMBOLIC`** — 여러 노드를 포함하는 상징 노드(건물 등). `lat`/`lng`는 대표 좌표(중심점)일 뿐 경로 계산에 쓰이지 않으며, **라우팅 그래프에 적재하지 않는다**([ROUTING.md](ROUTING.md) §3). 기존 `PlaceKind.BUILDING`을 대신한다.
- **출입구는 `node_type = ENTRANCE`인 자식 노드**다. `name`이 기존 `PlaceEntrance.label`("정문"·"후문"·"3층 연결통로")을 대신하고, 대표 입구 여부는 `properties.isPrimary`(boolean)로 표현한다.
- **강의실**은 `room_number`를 가진 노드이며 `parent_node_id`로 소속 건물(SYMBOLIC)을 가리킨다. 기존 `PlaceKind.ROOM`을 대신한다.
- `display_name` 파생: `room_number IS NOT NULL`이면 `"{parent.name} {room_number}호"`, 아니면 `name`과 동일.
- **`searchable = true`인 노드만 검색된다.** Notion의 "각 노드는 검색이 불가능한 노드일 수 있다"를 이 플래그가 표현한다. 곡선 표현용 `WAYPOINT`·`JUNCTION`은 `false`.

> **Place 3테이블 폐기 — 결정 기록 (2026-07-30).** 기존 `place` / `place_alias` / `place_entrance`를 제거하고 `Node` 중심으로 재편했다.
>
> **왜 바꿨나**: 기존 구조는 모든 목적지가 `Place`로 한 번, `Node`로 또 한 번 존재하는 **이중 정체성**을 가졌고 `place_entrance`가 그 접착제였다. 그 탓에 `place.floor`와 `node.floor`가 어긋날 수 있었고, 검색·라우팅이 항상 Place→PlaceEntrance→Node 3단 조인을 거쳤다. Notion 기획서는 처음부터 노드 중심이다 — "각 노드는 검색이 불가능한 노드일 수 있다", "어떤 노드는 여러 노드를 포함하고 있는 상징적인 노드일 수 있다", "편의시설에서 노드로 fk를 가질 수 있다".
>
> **무엇이 어디로 갔나**: `place` → 노드 자체(+ 편의시설 속성은 §2 `facility`) / `place_alias` → `node_alias` / `place_entrance` → `parent_node_id` 자기참조 + `node_type = ENTRANCE`. 테이블 수는 줄지 않지만 개념이 하나로 합쳐진다.
>
> **새로 지켜야 할 불변식**: SYMBOLIC 노드를 그래프에 적재하면 정문 → T동 → 후문으로 **0비용 관통 경로**가 생긴다. 적재 제외가 필수다. → [SPEC_ALIGNMENT.md §1](SPEC_ALIGNMENT.md#1-notion--claude-대조)

### §2. Edge / Facility

```sql
CREATE TABLE edge (
  id            BIGSERIAL PRIMARY KEY,
  from_node_id  BIGINT NOT NULL REFERENCES node(id),
  to_node_id    BIGINT NOT NULL REFERENCES node(id),
  weight        DOUBLE PRECISION NOT NULL,         -- 미터 기반
  edge_type     VARCHAR(20) NOT NULL,              -- CORRIDOR|OUTDOOR_PATH|STAIR|ELEVATOR|DOOR
  is_indoor     BOOLEAN NOT NULL,                  -- 이 구간이 실내인지. 실내/실외 판정의 단일 진실 원천
  bidirectional BOOLEAN NOT NULL DEFAULT true,
  properties    JSONB NOT NULL DEFAULT '{}'        -- roadName/corridorName/crosswalk 등 (transport는 edge_type에서 도출)
);
CREATE INDEX idx_edge_from ON edge(from_node_id);
CREATE INDEX idx_edge_to   ON edge(to_node_id);

-- Facility: 편의시설·교외 상점. 이름·좌표·검색은 node가 갖고 여기엔 속성만 둔다
CREATE TABLE facility (
  id         BIGSERIAL PRIMARY KEY,
  node_id    BIGINT NOT NULL REFERENCES node(id) ON DELETE CASCADE,
  category   VARCHAR(32) NOT NULL,
  on_campus  BOOLEAN NOT NULL DEFAULT true,   -- false = 주변상권(교외 상점)
  properties JSONB NOT NULL DEFAULT '{}',     -- 운영시간·이미지·주소 등
  created_at TIMESTAMP NOT NULL DEFAULT now(),
  updated_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_facility_node     ON facility(node_id);
CREATE INDEX idx_facility_category ON facility(category);
```

`facility` 규칙:
- **속성 전용 테이블**이다. 이름·좌표·층·검색 가능 여부는 전부 `node`가 가지며, `facility`는 카테고리와 부가 속성만 보유한다. 이렇게 해야 검색 단위가 `node` 하나로 유지되어 이중 정체성이 되살아나지 않는다.
- Notion "편의시설에서 노드로 fk를 가질 수 있다"를 그대로 따라 방향은 facility → node이며 `node_id`는 NOT NULL이다.
- `on_campus = false`는 교외 상점(Figma `주변상권`)이다. **해당 노드는 캠퍼스 그래프에 간선이 없어 라우팅 대상이 아니며**, 목록·상세 조회만 가능하다([API.md](API.md) §4).
- 운영시간·이미지·주소는 확정 전까지 `properties` JSONB에 둔다 → [SPEC_ALIGNMENT.md §4-4·§4-5](SPEC_ALIGNMENT.md#4-미반영-항목-백로그)

> ⚠️ **`facility.category` 값 집합 미확정.** 현재 `VARCHAR(32) NOT NULL`이며 enum이 확정되지 않았다. Notion 기획서의 "편의시설은 다양한 카테고리가 존재" 요구가 아직 해소되지 않은 상태다. Figma `편의시설` 화면은 9종(식당·카페·편의점·열람실·PC실·프린터기·도서 반납기·흡연 구역·기타)을 제시하나 **참고 후보일 뿐 확정이 아니다.** 확정 전까지 컬럼 정의는 위 DDL 그대로 유지한다. → [SPEC_ALIGNMENT.md §5-5](SPEC_ALIGNMENT.md#5-source-간-불일치--확정-설계와의-충돌)

> **실내/실외는 간선이 가진다 (확정, 2026-07-30).** 실내인지 야외인지는 **간선 자체**가 판단하며, **`node`에는 indoor 여부가 존재하지 않는다.** Notion 기획서의 "간선은 야외인지 실내인지 여부를 가지고 있다"를 그대로 따른 것이다.
>
> **왜 노드가 아니라 간선인가**: 실내/실외는 *지점*이 아니라 *구간*의 성질이다. 출입문 노드처럼 경계에 놓인 지점은 실내라고도 실외라고도 할 수 없어 노드 플래그로는 애초에 표현이 되지 않는다. 반면 간선은 "이 구간을 지나는 동안 실내인가"가 항상 하나로 정해진다.
>
> **왜 `edge_type`으로 대신할 수 없는가**: `edge_type`은 *이동 수단*(계단·엘리베이터·문·복도·보행로)이고 `is_indoor`는 *환경*이라 서로 직교한다. 옥외 계단, 건물 사이 실외 통로, 지하도처럼 `STAIR`·`DOOR`이면서 실외이거나 그 반대인 경우가 실제로 존재하므로 타입만으로는 결정할 수 없다.
>
> 이에 따라 `node.is_indoor`와 `idx_node_floor_indoor`를 제거하고 `edge.is_indoor`를 추가했다. 실내/실외에 의존하는 모든 판정(진입·이탈 step, 실내 회전 억제, `polyline[].indoor`, `context.indoor`)은 [ROUTING.md](ROUTING.md) §5의 **간선 기준 규칙**으로 재정의된다. → [SPEC_ALIGNMENT.md §4-14](SPEC_ALIGNMENT.md#4-미반영-항목-백로그)

### §3. enum (확정)

- **`NodeType`** (6개 고정): `WAYPOINT`, `JUNCTION`, `ENTRANCE`, `VERTICAL_LINK`, `POI`, `SYMBOLIC`
  - `SYMBOLIC`은 다른 노드를 포함하는 상징 노드(건물 등)이며 **그래프에 적재되지 않는 유일한 타입**이다.
  - 세부 속성(`isStair`, `isElevator`, `isPrimary`, `landmark`, `accessibility` 등)은 `properties` JSONB로 표현.
- **`EdgeType`**: `CORRIDOR`, `OUTDOOR_PATH`, `STAIR`, `ELEVATOR`, `DOOR`
- **`FacilityCategory`**: **값 집합 미확정** — 위 §2 경고 블록 참조.

`PlaceKind`(BUILDING/ROOM/FACILITY)는 폐기됐다. 대체 판별은 다음과 같다 — 건물 = `node_type = SYMBOLIC`, 강의실 = `room_number IS NOT NULL`, 편의시설 = `facility` 행 보유.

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
- 연관은 지연 로딩(`fetch = LAZY`)을 기본으로 한다. `Node.parent`는 `@ManyToOne(fetch = LAZY)` **자기참조 단방향**으로 두고, 자식 목록은 컬렉션 매핑 대신 `NodeRepository.findAllByParentNodeId(...)` 조회로 접근한다(상징 노드의 자식이 수십~수백 개가 될 수 있어 컬렉션 매핑은 부담).
- `Facility → Node`도 `@ManyToOne(LAZY)` 단방향. `Node → Facility` 역방향은 두지 않고 필요 시 `FacilityRepository.findByNodeId(...)`로 조회한다.
- enum 컬럼은 `@Enumerated(EnumType.STRING)`.

### §4. 시드 데이터 (V2__seed.sql)

작은 캠퍼스 모델로 다음 규모를 시드한다.

- **SYMBOLIC 노드 2~3개** (예: "공학관"/T동, "본관") — `searchable=true`, `parent_node_id=NULL`
- **강의실 5개** — `room_number` 보유, `parent_node_id`로 소속 건물, `searchable=true`
- **편의시설 1~2개 + 교외 상점 1개** — 각각 `facility` 행 보유. 교외 상점은 `on_campus=false`이며 간선을 붙이지 않는다
- 노드 총 ~30개 (위 검색 대상 노드 + `searchable=false`인 WAYPOINT·JUNCTION·VERTICAL_LINK)
- 간선 ~50개 (CORRIDOR, OUTDOOR_PATH, STAIR, ELEVATOR, DOOR) — SYMBOLIC 노드에는 간선을 붙이지 않는다

**다중 입구 케이스**: 공학관 SYMBOLIC 노드의 자식으로 `node_type = ENTRANCE` 노드 3개를 시드한다.
- `name="정문"`,        `properties = {"isPrimary": true}`
- `name="후문"`,        `properties = {"isPrimary": false}`
- `name="3층 연결통로"`, `properties = {"isPrimary": false}`

별칭 시드: 공학관 SYMBOLIC 노드에 `node_alias`로 `"공학관"`, `"T동"`, `"T"`, `"공학"` 등. 강의실(T501)에는 `"전자공학과 사무실"` 같은 노드 별칭.

좌표는 임의의 캠퍼스 영역(예: 위도 37.00~37.001, 경도 127.00~127.001) 안에서 일관되게 배치하여 Haversine 거리 계산이 의미를 갖도록 한다. SYMBOLIC 노드의 좌표는 자식 노드들의 중심점 근처면 충분하다(경로 계산에 쓰이지 않음).

## 검증 (Verification)

### 단위 테스트
- `NodePersistenceTest` (`@DataJpaTest`):
  - SYMBOLIC 노드 + 자식 ENTRANCE 3개 + 강의실 1개를 저장하고 `findAllByParentNodeId`로 재조회.
  - `searchable=false`인 WAYPOINT가 저장되고, `name`·`display_name`이 NULL로 남는지.
  - `display_name` 파생 규칙(`room_number` 보유 시 `"{parent.name} {room_number}호"`)이 기대대로 적용되는지.
  - JSONB `properties`에 `isPrimary` 등 임의 키-값을 저장하고 그대로 읽히는지.
  - `NodeAlias` 2개 cascade 저장 및 `UNIQUE(node_id, alias)` 위반 시 예외.
- `FacilityPersistenceTest`:
  - Facility 저장 후 `findByNodeId` 조회. `on_campus=false` 행이 정상 저장되는지.
  - 노드 삭제 시 `ON DELETE CASCADE`로 facility 행이 함께 사라지는지.
- `GraphPersistenceTest`:
  - Node·Edge 저장 후 `EdgeRepository.findAllByFromNodeId` 조회.
  - VERTICAL_LINK 노드 3층 체인 + ELEVATOR edge 1개 시나리오 검증.

### 통합 검증
- `./gradlew bootRun` 기동 후 PSQL로 시드 데이터 카운트 확인:
  ```sql
  SELECT
    (SELECT count(*) FROM node)                                  AS nodes,
    (SELECT count(*) FROM node WHERE searchable)                 AS searchable_nodes,
    (SELECT count(*) FROM node WHERE node_type = 'SYMBOLIC')     AS symbolic_nodes,
    (SELECT count(*) FROM node WHERE node_type = 'ENTRANCE')     AS entrances,
    (SELECT count(*) FROM node_alias)                            AS aliases,
    (SELECT count(*) FROM facility)                              AS facilities,
    (SELECT count(*) FROM edge)                                  AS edges;
  ```
  기대치: nodes ≈ 30, searchable_nodes ≥ 8, symbolic_nodes 2~3, entrances ≥ 5 (공학관 3 + 다른 건물 2 이상), aliases ≥ 5, facilities ≥ 2, edges ≈ 50.
- **불변식 확인** — SYMBOLIC 노드에는 간선이 붙어 있으면 안 된다(0행이어야 정상):
  ```sql
  SELECT count(*) FROM edge e
    JOIN node n ON n.id IN (e.from_node_id, e.to_node_id)
   WHERE n.node_type = 'SYMBOLIC';
  ```

## 참조 (References)

- 인프라 설정: [INFRASTRUCTURE.md](INFRASTRUCTURE.md)
- 그래프 사용처: [ROUTING.md](ROUTING.md)
- 검색 색인 매핑 원천: [SEARCH.md](SEARCH.md)
- 도메인 의사결정 배경: [../DRAFT.md](../DRAFT.md) §2~§5

## 장소 소개 프로필 추가 (2026-10-20)

V8은 기존 건물 `node.id`에 연결되는 `building_profile`과 기존 `facility.id`에 연결되는 `facility_profile`을 추가한다. 별도 장소 식별자를 만들지 않으며 검색·라우팅의 `nodeId`와 `NodeType`은 유지한다. 건물 공식명·소개·출입구·운영시간 및 출처를 그래프 `properties`와 분리하여 일반 지도 편집이나 시설 속성 수정으로 소개가 유실되지 않게 한다.

일반 호실 소개는 조회 시 건물 프로필에서 가져오고 시설은 자체 프로필을 사용한다. 원본 공란을 임의 문구나 시설 0개로 바꾸지 않는다. 상세 계약은 [PLACE_INFO_API.md](../docs/PLACE_INFO_API.md), 데이터 형식·ID 매핑·적재 검증은 [PLACE_CONTENT_IMPORT.md](../docs/PLACE_CONTENT_IMPORT.md)를 참고한다.
