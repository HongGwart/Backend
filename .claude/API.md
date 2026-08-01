# API.md — REST API 계약 및 컨트롤러

## 목표 (Goal)

외부 클라이언트에 노출되는 검색·라우팅·관리자 REST API의 계약(URI, 파라미터, 응답 스키마)을 확정하고, 그에 대응하는 컨트롤러·DTO·예외 처리를 구현한다.

**인증**: 사용자 대상 API(검색·라우팅)는 **인증 비대상으로 확정**한다. 즐겨찾기·기본 출발지·최근 검색 등 개인화 기능이 전부 프론트엔드 담당이므로, 서버가 사용자를 식별할 이유가 없다. 모든 응답은 요청 파라미터만으로 결정된다. 단 `/api/admin/**`의 무인증은 **1차 프로토타입 한정**이며 운영 전 보호가 필요하다(§3 참조).

## 선행조건 (Prerequisites)

- [ROUTING.md](ROUTING.md) 완료: `RouteService.route(...)` 호출 가능.
- [SEARCH.md](SEARCH.md) 완료: `SearchService.autocomplete(...)`, `findById(...)` 호출 가능.
- [DATA_MODEL.md](DATA_MODEL.md) 완료: 도메인 엔티티 CRUD 가능.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/java/com/honggwart/map/search/api/SearchController.java` | 신규 | 자동완성·상세 조회 |
| `../src/main/java/com/honggwart/map/search/api/dto/*` | 신규 | 응답 DTO (SEARCH.md와 공유) |
| `../src/main/java/com/honggwart/map/routing/api/RouteController.java` | 신규 | 길찾기 |
| `../src/main/java/com/honggwart/map/routing/api/dto/*` | 신규 | RouteResponse, StepDto, PolylinePointDto 등 |
| `../src/main/java/com/honggwart/map/admin/api/AdminController.java` | 신규 | Node·Edge·Facility CRUD + reload/reindex |
| `../src/main/java/com/honggwart/map/admin/api/dto/*` | 신규 | 관리자 요청·응답 DTO |
| `../src/main/java/com/honggwart/map/common/web/ApiExceptionHandler.java` | 신규 | `@RestControllerAdvice`로 400/404 매핑 |

## 구현 (Implementation)

### §1. 검색 API

#### `GET /api/search/autocomplete`

```
GET /api/search/autocomplete?q=T&limit=10
→ 200
{
  "suggestions": [
    { "nodeId": 101, "displayName": "공학관 501호", "nodeType": "POI",      "category": null },
    { "nodeId": 1,   "displayName": "공학관",       "nodeType": "SYMBOLIC", "category": null }
  ]
}
```

- 파라미터: `q`(required, 1자 이상), `limit`(optional, 기본 10, 최대 50).
- 빈 q는 400.
- 응답 단위는 `node_id`. **`searchable = true`인 노드만** 결과에 나온다([SEARCH.md](SEARCH.md) §2). ES 쿼리 후 중복 제거하고 weight 순 정렬은 [SEARCH.md](SEARCH.md) §5에서 처리.
- `category`는 해당 노드에 `facility` 행이 있을 때만 채워지고 없으면 `null`.
- 입력 정규화(NFC, 소문자, 공백 단일화)는 ES analyzer가 담당. 컨트롤러는 trim만.

#### `GET /api/nodes/{nodeId}`

```jsonc
GET /api/nodes/101
→ 200
{
  "nodeId": 101,
  "nodeType": "POI",
  "displayName": "공학관 501호",
  "floor": 5,
  "roomNumber": "501",
  "parent": { "nodeId": 1, "displayName": "공학관" },   // 없으면 null
  "entrances": [                                         // 자식 중 node_type=ENTRANCE
    { "nodeId": 551, "name": "정문", "isPrimary": true },
    { "nodeId": 552, "name": "후문", "isPrimary": false }
  ],
  "facility": { "category": "CAFE", "onCampus": true }   // facility 행 없으면 null
}
```

- 미존재 nodeId는 404.
- `parent`는 `parent_node_id`가 가리키는 노드의 요약. `entrances`는 **자식 중 `node_type = ENTRANCE`인 노드 목록**이며, `name`이 이전 계약의 `label`을, `isPrimary`가 `properties.isPrimary`를 대신한다.
- `facility`는 편의시설·교외 상점일 때만 채워진다. `onCampus = false`면 주변상권(Figma `주변상권`)이며, **그래프에 간선이 없어 이 노드를 목적지로 하는 라우팅은 404**가 된다(§4).
- 데이터 원천은 PostgreSQL (`SearchService.findById`).

### §2. 라우팅 API

#### `GET /api/route`

응답은 **경로 후보 배열**이다. 모드마다 한 개씩, 최대 3개를 한 번에 반환한다.

```jsonc
GET /api/route?fromNodeId=101&toNodeId=250
→ 200
{
  "routes": [
  {
    "mode": "INDOOR_PREFERRED",       // 이 후보를 만들어낸 라우팅 모드
    "summary": {
      "distanceMeters": 450,          // 가중치 적용 전 raw weight(미터) 합
      "durationSeconds": 418,         // 추정 보행 시간 (거리 / 1.2 m/s)
      "floorChanges": 1,
      "bound": {                      // 경로 전체 바운딩 박스 (클라 지도 auto-fit)
        "minLat": 37.5517275, "minLng": 126.922741,
        "maxLat": 37.5527698, "maxLng": 126.9266102
      },
      "features": {                   // 선택된 경로상 시설 통과 횟수 (EdgeType에서 파생)
        "stairs": 0, "elevators": 1, "doors": 2, "crosswalks": 1
      }
    },

    "from": { "nodeId": 101, "usedNodeId": 551, "entranceName": "정문", "multiEntrance": false },
    "to":   { "nodeId": 250, "usedNodeId": 902, "entranceName": "후문", "multiEntrance": true },

    // (1) 렌더링용 전체 노드열 — 곡선 포함 모든 점 (점별 메타 보유)
    "polyline": [
      { "lat": 37.5517275, "lng": 126.9266102, "floor": 1, "indoor": true }
      // ... 모든 노드
    ],

    // (2) 안내용 step — 의미 있는 지점만. 각 step은 표시할 지도 context를 보유
    "steps": [
    {
      "type": "DEPART",
      "instruction": "공학관 정문에서 출발합니다",
      "distanceMeters": 0, "durationSeconds": 0,
      "polylineRange": [0, 0],
      "context": { "indoor": true, "buildingNodeId": 1, "buildingName": "공학관", "floor": 1 },
      "road": null, "landmark": null
    },
    {
      "type": "TURN_LEFT",
      "instruction": "좌회전 후 직진하세요",
      "distanceMeters": 202, "durationSeconds": 184,
      "polylineRange": [1, 12],
      "context": { "indoor": false, "buildingNodeId": null, "buildingName": null, "floor": null },
      "road": "와우산로",
      "landmark": { "nodeId": 320, "name": "다윈브이스토리미술학원", "lat": 37.5527532, "lng": 126.924372 }
    },
    {
      "type": "ENTER_BUILDING",
      "instruction": "본관 안으로 들어가세요",
      "distanceMeters": 5, "durationSeconds": 4,
      "polylineRange": [12, 13],
      "context": { "indoor": true, "buildingNodeId": 2, "buildingName": "본관", "floor": 1 },
      "road": null, "landmark": null
    },
    {
      "type": "FLOOR_CHANGE",
      "instruction": "엘리베이터로 5층까지 올라가세요",
      "distanceMeters": 0, "durationSeconds": 30,
      "polylineRange": [13, 14],
      "context": { "indoor": true, "buildingNodeId": 2, "buildingName": "본관", "floor": 5 },
      "meta": { "fromFloor": 1, "toFloor": 5, "transport": "ELEVATOR" },
      "road": null, "landmark": null
    },
    {
      "type": "ARRIVE",
      "instruction": "본관 501호에 도착했습니다",
      "distanceMeters": 0, "durationSeconds": 0,
      "polylineRange": [14, 14],
      "context": { "indoor": true, "buildingNodeId": 2, "buildingName": "본관", "floor": 5 },
      "road": null, "landmark": null
    }
    ]
  },

  // 나머지 후보도 동일한 구조. mode만 다르다.
  { "mode": "SHORTEST",        "summary": { ... }, "from": { ... }, "to": { ... }, "polyline": [ ... ], "steps": [ ... ] },
  { "mode": "STAIR_AVOIDANCE", "summary": { ... }, "from": { ... }, "to": { ... }, "polyline": [ ... ], "steps": [ ... ] }
  ]
}
```

**파라미터**

- `fromNodeId` (long, required)
- `toNodeId`   (long, required)
- `mode`        (enum, optional) — `SHORTEST` | `INDOOR_PREFERRED` | `STAIR_AVOIDANCE`. **생략 시 3개 모드 전부**를 계산해 반환하고, 지정 시 해당 모드 1개만 반환한다.

**UI 라벨 ↔ `mode` 매핑** (Figma `길 찾기_옵션 선택`의 `chip_option` 3종)

| Figma 칩 라벨 | `mode` |
|---------------|--------|
| 최단 경로 | `SHORTEST` |
| 비 회피 | `INDOOR_PREFERRED` |
| 계단 회피 | `STAIR_AVOIDANCE` |

**필드 의미 — routes**

경로 후보 배열. Figma `길 찾기_경로 선택`이 후보 3개를 동시에 제시하고 `길 찾기_옵션 선택`이 그중 하나로 좁히는 구조를, **하나의 계약**으로 덮는다.

- `routes[].mode`: 이 후보를 만들어낸 라우팅 모드. 클라이언트는 이 값으로 후보 카드의 모드 라벨(최단 경로 / 비 회피 / 계단 회피)을 렌더링한다.
- **순서 고정**: `SHORTEST` → `INDOOR_PREFERRED` → `STAIR_AVOIDANCE` (= `RoutingMode` 선언 순서 = Figma `chip_option` 배치 순서). 클라이언트가 정렬할 필요 없다.
- **중복 병합 안 함**: 두 모드가 동일한 경로를 산출해도 각각 별도 원소로 반환한다. 후보마다 모드 라벨을 붙여야 하므로 병합하면 화면을 그릴 수 없다.
- **일부 모드 실패 시 생략**: 특정 모드에서 경로가 성립하지 않으면(예: 엘리베이터가 모델링되지 않은 건물에 `STAIR_AVOIDANCE`) 그 원소만 빠져 `routes` 길이가 3 미만이 될 수 있다. **모든 모드가 실패하면 404** (§4 참조).
- **응답은 항상 배열**이다. `mode`를 지정해 1개만 받을 때도 `routes`는 길이 1의 배열이므로, 클라이언트 파싱 분기가 필요 없다.
- `routes[].from.nodeId` / `to.nodeId`는 모든 원소에서 동일하지만, **`usedNodeId`·`entranceName`은 원소마다 다를 수 있다** — 다중 입구를 가진 상징 노드에서는 모드에 따라 최적 입구가 갈리기 때문이다([ROUTING.md](ROUTING.md) §4).

아래 `summary` / `from`·`to` / `polyline` / `steps` 설명은 모두 **`routes[]`의 각 원소 안에서** 해석한다.

**필드 의미 — summary**

- `distanceMeters`: 가중치 적용 전 raw weight(미터) 합. `durationSeconds`: 추정 보행 시간(거리 / 1.2 m/s).
- `bound`: 전체 polyline을 감싸는 최소/최대 위경도(`{minLat,minLng,maxLat,maxLng}`). 클라이언트 지도 초기 줌/센터링용. (Naver의 `[lng,lat]` 배열 대신 우리 `{lat,lng}` 관례를 따른 객체 형태.)
- `features`: 선택된 경로가 통과한 시설 횟수. `EdgeType`에서 집계 — `stairs`(STAIR), `elevators`(ELEVATOR), `doors`(DOOR 간선 통과 수). `crosswalks`는 `edge.properties.crosswalk==true` 카운트(미모델링 시 0). 실내외 경계 통과 횟수는 `doors`가 아니라 `steps[]`의 `ENTER_BUILDING`/`EXIT_BUILDING` 개수로 센다 — 경계는 `edge.is_indoor`가 바뀌는 지점이고 `DOOR` 타입과 항상 일치하지는 않기 때문이다. RAMP(경사로) 및 Naver의 overpass/underpass/escalator/steppingstone은 본 도메인 비대상이라 제외.

**필드 의미 — from/to**

- `from.nodeId` / `to.nodeId`: 사용자가 검색·지정한 노드. `usedNodeId`는 실제로 경로가 출발/도착한 노드이며, 검색 노드가 `SYMBOLIC`이면 그 자손 ENTRANCE 노드 중 하나가 된다(RouteService가 [ROUTING.md](ROUTING.md) §4 다중 출발/도착 Dijkstra로 자동 선택). 검색 노드가 SYMBOLIC이 아니면 `usedNodeId == nodeId`.
- `entranceName`: `usedNodeId` 노드의 `name`("정문"·"후문"·"3층 연결통로"). 출입구가 아니면 null.
- `multiEntrance`: 검색 노드가 `node_type = ENTRANCE`인 자식을 2개 이상 가질 때 `true` (Naver `ways[].multiEntrance` 대응, 클라 UI 힌트).

**필드 의미 — polyline**

- 지도 렌더링용 전체 노드열. 곡선이면 모든 점이 포함됨. 각 점은 `{ lat, lng, floor, indoor }`. 건물 식별자는 점에 넣지 않고 step `context`로만 노출한다.
- `indoor`는 **파생 필드**다. 실내/실외는 노드가 아니라 **간선**이 가지므로([DATA_MODEL.md](DATA_MODEL.md) §2), 각 점은 **자신에서 출발하는 간선의 `is_indoor`**를 싣는다. 마지막 점은 직전 값을 복사한다. 따라서 클라이언트는 점 `i`와 `i+1` 사이 선분을 그릴 때 `polyline[i].indoor`를 그대로 스타일로 쓰면 된다([ROUTING.md](ROUTING.md) §5).

**필드 의미 — steps**

- `distanceMeters` / `durationSeconds`: 해당 step의 `polylineRange` 구간 edge들의 거리/시간 합.
- `polylineRange = [startIndex, endIndex]`: 해당 step이 덮는 polyline 인덱스 구간. 곡선은 단일 step의 range 안에 흡수됨.
- `context`: **이 step 동안 화면에 표시할 지도**. `indoor=false`면 실외 기본 지도, `indoor=true`면 `buildingNodeId`의 `floor` 평면도를 오버레이한다. 전환 step(`ENTER_BUILDING`/`EXIT_BUILDING`/`FLOOR_CHANGE`) 사이 구간은 context가 불변이므로 step당 단일 값이 보장된다. `FLOOR_CHANGE`의 `context.floor`는 이동 후 도착 층(`meta.toFloor`)이다. (지도 평면도 에셋 자체는 클라이언트 책임 — 백엔드는 `(buildingNodeId, floor)` 키만 제공한다.)
- `road`: 실외 도로명 또는 실내 통로/복도명 (`edge.properties.roadName`/`corridorName`에서 파생, nullable).
- `landmark`: step이 참조하는 랜드마크 POI `{ nodeId?, name, lat, lng }` (`node.properties.landmark` 또는 인접 POI 노드에서 파생, nullable).

**StepType enum**

`DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | ARRIVE`

**FLOOR_CHANGE.meta**

```json
{ "fromFloor": 1, "toFloor": 5, "transport": "ELEVATOR" }
```

`transport`는 `STAIR` | `ELEVATOR` (해당 구간 Edge.edge_type에서 도출).

**에러**

- 미존재 nodeId → 404 + 에러 메시지.
- **모든** 모드에서 경로 없음(연결 안 됨) → 404. 일부 모드만 실패한 경우는 200이며, 성립한 후보만 `routes`에 담긴다.
- **그래프에 연결되지 않은 노드**(교외 상점처럼 `facility.on_campus = false`이고 간선이 없는 노드, 또는 ENTRANCE 자손이 없는 SYMBOLIC 노드)를 출발·도착으로 주면 전 모드가 실패하므로 404다.
- 잘못된 mode → 400.

### §3. 관리자 API (1차: 인증 없음)

`/api/admin/**` 하위. **인증 미적용** — 1차 프로토타입 한정. 운영 전 Spring Security 도입 필수.

#### Node / NodeAlias CRUD

```
POST   /api/admin/nodes                 # 생성 (parent_node_id·node_type·searchable·room_number 포함)
PUT    /api/admin/nodes/{id}
DELETE /api/admin/nodes/{id}
POST   /api/admin/nodes/{id}/aliases
DELETE /api/admin/nodes/{id}/aliases/{aliasId}
```

- 출입구 등록에 별도 엔드포인트는 없다. `node_type = ENTRANCE`이고 `parent_node_id`가 건물을 가리키는 **일반 노드를 생성하면 그것이 곧 출입구**다(이전 계약의 `/places/{id}/entrances` 2개를 대체).
- 대표 입구 지정은 `properties.isPrimary = true`로 한다.

#### Edge CRUD

```
POST   /api/admin/edges
PUT    /api/admin/edges/{id}
DELETE /api/admin/edges/{id}
```

#### Facility CRUD

```
POST   /api/admin/facilities            # { nodeId, category, onCampus, properties }
PUT    /api/admin/facilities/{id}
DELETE /api/admin/facilities/{id}
```

- `nodeId`는 필수다. 편의시설의 이름·좌표·검색 가능 여부는 **노드 쪽에서** 설정한다([DATA_MODEL.md](DATA_MODEL.md) §2).

#### 운영 작업

```
POST   /api/admin/graph/reload          # GraphRegistry 수동 재빌드
POST   /api/admin/index/reindex         # ES 전체 재색인
```

#### 동기화 트리거

- Node·NodeAlias·Facility 변경 트랜잭션 커밋 후 → `NodePersistedEvent` 발행 → [SEARCH.md](SEARCH.md) `NodeIndexer`가 수신해 ES 색인 갱신.
- Node·Edge 변경 트랜잭션 커밋 후 → `GraphChangedEvent` 발행 → [ROUTING.md](ROUTING.md) `GraphRegistry.reload()` 호출.
- 이벤트 발행 책임은 `AdminController`(또는 그가 호출하는 서비스 계층)에 있다.

**경고**: 이 영역의 모든 엔드포인트는 1차 프로토타입 한정 인증 없음. 실제 사용자에게 공개 가능한 환경에서는 반드시 인증 미들웨어를 거쳐야 한다.

### §4. 공통 처리

- DTO에는 Bean Validation(`@NotNull`, `@Positive` 등)을 적용.
- `@RestControllerAdvice`로 `MethodArgumentNotValidException` → 400, `EntityNotFoundException` 등 → 404로 매핑.
- 응답 일관성: 모든 4xx/5xx는 `{ "error": { "code": "...", "message": "..." } }` 형태.

## 검증 (Verification)

### MockMvc 테스트 (단위·슬라이스)
- `SearchControllerTest`: `q` 누락 → 400, 정상 응답 JSON 구조 검증, `limit` 상한 초과 → 400.
- `RouteControllerTest`: 미존재 nodeId → 404. **mode 누락 시 `routes`에 3개 후보가 `SHORTEST` → `INDOOR_PREFERRED` → `STAIR_AVOIDANCE` 순서로 담기는지**, 각 원소가 `mode`를 갖는지. `mode` 지정 시 길이 1의 **배열**로 오는지(단일 객체가 아님). 모든 모드 실패 시 404.
- `AdminControllerTest`: Node 생성 후 200/201과 Location 헤더, `parent_node_id`를 지정한 자식 노드가 부모의 `entrances`에 반영되는지, Facility CRUD가 동작하는지.

### 통합 테스트 (Testcontainers)
- `RouteIntegrationTest`: PG+ES 컨테이너 기동 → 시드 → `/api/route?fromNodeId=..&toNodeId=..` 호출 → `routes[]` 각 후보의 polyline·steps 검증. (라우팅 도메인 로직 검증은 [ROUTING.md](ROUTING.md), 본 영역은 HTTP 계약 검증.)
- `SearchIntegrationTest`: `/api/search/autocomplete?q=T` 호출 → 응답 형식·중복 제거 검증. (검색 도메인 로직 검증은 [SEARCH.md](SEARCH.md).)
- `AdminFlowTest`:
  - Node 생성 → `/api/nodes/{id}`로 조회 가능.
  - `node_type=ENTRANCE`인 자식 노드 등록 → 곧바로 `/api/route` 호출 시 새 입구가 사용 가능.
  - Node/Edge 생성 → `/api/admin/graph/reload` 호출 후 그 노드를 경유하는 경로가 라우팅 결과에 등장.
  - `/api/admin/index/reindex` 호출 후 자동완성이 정상 동작.

### 수동 검증 (curl 시나리오)

```bash
docker-compose up -d
./gradlew bootRun

# 자동완성
curl "http://localhost:8080/api/search/autocomplete?q=공학"

# 상세 조회
curl "http://localhost:8080/api/nodes/1"

# 길찾기 — mode 생략 시 후보 3개가 한 번에 온다
curl "http://localhost:8080/api/route?fromNodeId=1&toNodeId=2"

# routes[]가 SHORTEST → INDOOR_PREFERRED → STAIR_AVOIDANCE 순서인지 확인
curl -s "http://localhost:8080/api/route?fromNodeId=1&toNodeId=2" | jq '[.routes[].mode]'

# 모드별로 summary.distanceMeters와 summary.floorChanges가 달라지는지 확인
curl -s "http://localhost:8080/api/route?fromNodeId=1&toNodeId=2" \
  | jq '.routes[] | {mode, d: .summary.distanceMeters, f: .summary.floorChanges}'

# mode 필터 — 길이 1의 배열이어야 한다(단일 객체가 아님)
curl -s "http://localhost:8080/api/route?fromNodeId=1&toNodeId=2&mode=STAIR_AVOIDANCE" | jq '.routes | length'
```

## 참조 (References)

- 라우팅 도메인: [ROUTING.md](ROUTING.md)
- 검색 도메인: [SEARCH.md](SEARCH.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 인프라(애플리케이션 기동): [INFRASTRUCTURE.md](INFRASTRUCTURE.md)
- 설계 배경: [../DRAFT.md](../DRAFT.md) §4.7, §5.6, §5.7
