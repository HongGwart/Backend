# API.md — REST API 계약 및 컨트롤러

## 목표 (Goal)

외부 클라이언트에 노출되는 검색·라우팅·관리자 REST API의 계약(URI, 파라미터, 응답 스키마)을 확정하고, 그에 대응하는 컨트롤러·DTO·예외 처리를 구현한다. 1차 프로토타입은 **인증 없이** 모든 엔드포인트를 노출한다(운영 전 Spring Security 도입 필수).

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
| `../src/main/java/com/honggwart/map/admin/api/AdminController.java` | 신규 | Place·Node·Edge CRUD + reload/reindex |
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
    { "placeId": 101, "displayName": "공학관 501호", "kind": "ROOM", "category": "OFFICE" },
    { "placeId": 1,   "displayName": "공학관",       "kind": "BUILDING" }
  ]
}
```

- 파라미터: `q`(required, 1자 이상), `limit`(optional, 기본 10, 최대 50).
- 빈 q는 400.
- 응답 단위는 `place_id`. ES 쿼리 후 중복 제거하고 weight 순 정렬은 [SEARCH.md](SEARCH.md) §5에서 처리.
- 입력 정규화(NFC, 소문자, 공백 단일화)는 ES analyzer가 담당. 컨트롤러는 trim만.

#### `GET /api/places/{placeId}`

```
GET /api/places/101
→ 200
{
  "placeId": 101,
  "kind": "ROOM",
  "displayName": "공학관 501호",
  "category": "OFFICE",
  "parentPlace": { "placeId": 1, "displayName": "공학관" },
  "entrances": [
    { "label": "정문", "nodeId": 551, "isPrimary": true },
    { "label": "후문", "nodeId": 552, "isPrimary": false }
  ]
}
```

- 미존재 placeId는 404.
- 데이터 원천은 PostgreSQL (`SearchService.findById`).

### §2. 라우팅 API

#### `GET /api/route`

```jsonc
GET /api/route?fromPlaceId=101&toPlaceId=250&mode=INDOOR_PREFERRED
→ 200
{
  "summary": {
    "distanceMeters": 450,            // 가중치 적용 전 raw weight(미터) 합
    "durationSeconds": 418,           // 추정 보행 시간 (거리 / 1.2 m/s)
    "floorChanges": 1,
    "mode": "INDOOR_PREFERRED",
    "bound": {                        // 경로 전체 바운딩 박스 (클라 지도 auto-fit)
      "minLat": 37.5517275, "minLng": 126.922741,
      "maxLat": 37.5527698, "maxLng": 126.9266102
    },
    "features": {                     // 선택된 경로상 시설 통과 횟수 (EdgeType에서 파생)
      "stairs": 0, "elevators": 1, "ramps": 0, "doors": 2, "crosswalks": 1
    }
  },

  "from": { "placeId": 101, "entranceLabel": "정문", "nodeId": 551, "multiEntrance": false },
  "to":   { "placeId": 250, "entranceLabel": "후문", "nodeId": 902, "multiEntrance": true },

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
      "context": { "indoor": true, "buildingPlaceId": 1, "buildingName": "공학관", "floor": 1 },
      "road": null, "landmark": null
    },
    {
      "type": "TURN_LEFT",
      "instruction": "좌회전 후 직진하세요",
      "distanceMeters": 202, "durationSeconds": 184,
      "polylineRange": [1, 12],
      "context": { "indoor": false, "buildingPlaceId": null, "buildingName": null, "floor": null },
      "road": "와우산로",
      "landmark": { "placeId": 320, "name": "다윈브이스토리미술학원", "lat": 37.5527532, "lng": 126.924372 }
    },
    {
      "type": "ENTER_BUILDING",
      "instruction": "본관 안으로 들어가세요",
      "distanceMeters": 5, "durationSeconds": 4,
      "polylineRange": [12, 13],
      "context": { "indoor": true, "buildingPlaceId": 2, "buildingName": "본관", "floor": 1 },
      "road": null, "landmark": null
    },
    {
      "type": "FLOOR_CHANGE",
      "instruction": "엘리베이터로 5층까지 올라가세요",
      "distanceMeters": 0, "durationSeconds": 30,
      "polylineRange": [13, 14],
      "context": { "indoor": true, "buildingPlaceId": 2, "buildingName": "본관", "floor": 5 },
      "meta": { "fromFloor": 1, "toFloor": 5, "transport": "ELEVATOR" },
      "road": null, "landmark": null
    },
    {
      "type": "ARRIVE",
      "instruction": "본관 501호에 도착했습니다",
      "distanceMeters": 0, "durationSeconds": 0,
      "polylineRange": [14, 14],
      "context": { "indoor": true, "buildingPlaceId": 2, "buildingName": "본관", "floor": 5 },
      "road": null, "landmark": null
    }
  ]
}
```

**파라미터**

- `fromPlaceId` (long, required)
- `toPlaceId`   (long, required)
- `mode`        (enum, optional, 기본 `SHORTEST`) — `SHORTEST` | `INDOOR_PREFERRED` | `STAIR_AVOIDANCE`

**필드 의미 — summary**

- `distanceMeters`: 가중치 적용 전 raw weight(미터) 합. `durationSeconds`: 추정 보행 시간(거리 / 1.2 m/s).
- `bound`: 전체 polyline을 감싸는 최소/최대 위경도(`{minLat,minLng,maxLat,maxLng}`). 클라이언트 지도 초기 줌/센터링용. (Naver의 `[lng,lat]` 배열 대신 우리 `{lat,lng}` 관례를 따른 객체 형태.)
- `features`: 선택된 경로가 통과한 시설 횟수. `EdgeType`에서 집계 — `stairs`(STAIR), `elevators`(ELEVATOR), `ramps`(RAMP), `doors`(DOOR=실내외 경계 통과 수). `crosswalks`는 `edge.properties.crosswalk==true` 카운트(미모델링 시 0). Naver의 overpass/underpass/escalator/steppingstone은 본 도메인 비대상이라 제외.

**필드 의미 — from/to**

- `from.entranceLabel` / `to.entranceLabel`: 다중 입구 중 실제 사용된 입구의 label (RouteService가 [ROUTING.md](ROUTING.md) §4 다중 출발/도착 Dijkstra로 자동 선택).
- `multiEntrance`: 해당 Place가 `PlaceEntrance`를 2개 이상 가질 때 `true` (Naver `ways[].multiEntrance` 대응, 클라 UI 힌트).

**필드 의미 — polyline**

- 지도 렌더링용 전체 노드열. 곡선이면 모든 점이 포함됨. 각 점은 `{ lat, lng, floor, indoor }`. 건물 식별자는 점에 넣지 않고 step `context`로만 노출한다.

**필드 의미 — steps**

- `distanceMeters` / `durationSeconds`: 해당 step의 `polylineRange` 구간 edge들의 거리/시간 합.
- `polylineRange = [startIndex, endIndex]`: 해당 step이 덮는 polyline 인덱스 구간. 곡선은 단일 step의 range 안에 흡수됨.
- `context`: **이 step 동안 화면에 표시할 지도**. `indoor=false`면 실외 기본 지도, `indoor=true`면 `buildingPlaceId`의 `floor` 평면도를 오버레이한다. 전환 step(`ENTER_BUILDING`/`EXIT_BUILDING`/`FLOOR_CHANGE`) 사이 구간은 context가 불변이므로 step당 단일 값이 보장된다. `FLOOR_CHANGE`의 `context.floor`는 이동 후 도착 층(`meta.toFloor`)이다. (지도 평면도 에셋 자체는 클라이언트 책임 — 백엔드는 `(buildingPlaceId, floor)` 키만 제공한다.)
- `road`: 실외 도로명 또는 실내 통로/복도명 (`edge.properties.roadName`/`corridorName`에서 파생, nullable).
- `landmark`: step이 참조하는 랜드마크 POI `{ placeId?, name, lat, lng }` (`node.properties.landmark` 또는 인접 POI Place에서 파생, nullable).

**StepType enum**

`DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | ARRIVE`

**FLOOR_CHANGE.meta**

```json
{ "fromFloor": 1, "toFloor": 5, "transport": "ELEVATOR" }
```

`transport`는 `STAIR` | `ELEVATOR` (해당 구간 Edge.edge_type에서 도출).

**에러**

- 미존재 placeId, 경로 없음(연결 안 됨) → 404 + 에러 메시지.
- 잘못된 mode → 400.

### §3. 관리자 API (1차: 인증 없음)

`/api/admin/**` 하위. **인증 미적용** — 1차 프로토타입 한정. 운영 전 Spring Security 도입 필수.

#### Place CRUD

```
POST   /api/admin/places                # Place 생성
PUT    /api/admin/places/{id}
DELETE /api/admin/places/{id}
POST   /api/admin/places/{id}/aliases
DELETE /api/admin/places/{id}/aliases/{aliasId}
POST   /api/admin/places/{id}/entrances # PlaceEntrance 등록
DELETE /api/admin/places/{id}/entrances/{entranceId}
```

#### Node/Edge CRUD

```
POST   /api/admin/nodes
PUT    /api/admin/nodes/{id}
DELETE /api/admin/nodes/{id}
POST   /api/admin/edges
PUT    /api/admin/edges/{id}
DELETE /api/admin/edges/{id}
```

#### 운영 작업

```
POST   /api/admin/graph/reload          # GraphRegistry 수동 재빌드
POST   /api/admin/index/reindex         # ES 전체 재색인
```

#### 동기화 트리거

- Place·PlaceAlias·PlaceEntrance 변경 트랜잭션 커밋 후 → `PlacePersistedEvent` 발행 → [SEARCH.md](SEARCH.md) `PlaceIndexer`가 수신해 ES 색인 갱신.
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
- `RouteControllerTest`: 미존재 placeId → 404, mode 누락 시 기본값 `SHORTEST` 적용.
- `AdminControllerTest`: Place 생성 후 200/201과 Location 헤더, `entrances` POST 시 PlaceEntrance가 생성되는지.

### 통합 테스트 (Testcontainers)
- `RouteIntegrationTest`: PG+ES 컨테이너 기동 → 시드 → `/api/route?...&mode=INDOOR_PREFERRED` 호출 → polyline·steps 검증. (라우팅 도메인 로직 검증은 [ROUTING.md](ROUTING.md), 본 영역은 HTTP 계약 검증.)
- `SearchIntegrationTest`: `/api/search/autocomplete?q=T` 호출 → 응답 형식·중복 제거 검증. (검색 도메인 로직 검증은 [SEARCH.md](SEARCH.md).)
- `AdminFlowTest`:
  - Place 생성 → `/api/places/{id}`로 조회 가능.
  - PlaceEntrance 등록 → 곧바로 `/api/route` 호출 시 새 입구가 사용 가능.
  - Node/Edge 생성 → `/api/admin/graph/reload` 호출 후 그 노드를 경유하는 경로가 라우팅 결과에 등장.
  - `/api/admin/index/reindex` 호출 후 자동완성이 정상 동작.

### 수동 검증 (curl 시나리오)

```bash
docker-compose up -d
./gradlew bootRun

# 자동완성
curl "http://localhost:8080/api/search/autocomplete?q=공학"

# 상세 조회
curl "http://localhost:8080/api/places/1"

# 길찾기 (3가지 모드를 같은 from/to로)
curl "http://localhost:8080/api/route?fromPlaceId=1&toPlaceId=2&mode=SHORTEST"
curl "http://localhost:8080/api/route?fromPlaceId=1&toPlaceId=2&mode=INDOOR_PREFERRED"
curl "http://localhost:8080/api/route?fromPlaceId=1&toPlaceId=2&mode=STAIR_AVOIDANCE"

# 모드별로 summary.distanceMeters와 summary.floorChanges가 달라지는지 확인.
```

## 참조 (References)

- 라우팅 도메인: [ROUTING.md](ROUTING.md)
- 검색 도메인: [SEARCH.md](SEARCH.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 인프라(애플리케이션 기동): [INFRASTRUCTURE.md](INFRASTRUCTURE.md)
- 설계 배경: [../DRAFT.md](../DRAFT.md) §4.7, §5.6, §5.7
