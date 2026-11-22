# API.md — REST API 계약 및 컨트롤러

## 목표 (Goal)

외부 클라이언트에 노출되는 검색·라우팅·관리자 REST API의 계약(URI, 파라미터, 응답 스키마)을 확정하고, 그에 대응하는 컨트롤러·DTO·예외 처리를 구현한다.

**인증**: 사용자 대상 API(검색·라우팅)는 **인증 비대상으로 확정**한다. 즐겨찾기·기본 출발지·최근 검색 등 개인화 기능이 전부 프론트엔드 담당이므로, 서버가 사용자를 식별할 이유가 없다. 길찾기 혼잡 표시는 요청 파라미터와 서버의 요청 기준 시각으로 결정된다. 사용자를 식별하는 정보는 사용하지 않는다. 단 `/api/admin/**`의 무인증은 **1차 프로토타입 한정**이며 운영 전 보호가 필요하다(§3 참조).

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

응답 객체는 `status`, 최상위 `summary`, `routes`를 갖는다. 일반 성공은 `status="ROUTES_FOUND"`, `summary=null`이며 `routes`에 모드마다 한 개씩 최대 3개 후보를 반환한다. 같은 장소의 성공은 `status="SAME_PLACE"`, `summary={"distanceMeters":0,"durationSeconds":0}`, `routes=[]`다.

장소 식별자·동일 장소 판정은 [장소 모델 API](../docs/PLACE_MODEL_API.md)를 따른다. #13에서 추가하는 실내 비율·엘리베이터 혼잡 필드는 [프론트엔드 인계 명세](../docs/ROUTE_INDICATORS_API.md)에 정리한다. 이 문서는 구현 계약이며, 새 필드의 서비스 배포·검증 완료를 의미하지 않는다.

아래는 V2 통합 테스트 fixture의 숫자 노드 경로(`fromNodeId=103` 공학관 101호 → `toNodeId=201` 학생회관 카페)를 사용한 응답 계약 예시다. 장소 매핑이 없는 경우를 나타내므로 `placeId`는 null이다. 실내 보행 83m / 전체 보행 177m를 반올림한 `indoorPercent`는 47이다. 운영 DB에서는 V5가 V2 시드를 지우므로 예시 ID를 서비스 데이터로 사용하지 않는다. 신규 필드는 구현 후 고정 시계 테스트와 배포 응답으로 확인한다.

아래 설명에서 **공용 구간**은 다음 중 하나에 해당하는 간선 구간을 말한다. 공용 구간에서는 건물·층을 특정하지 않는다(`context`의 건물·층 필드가 비고, 층 이동 안내도 층 번호 없이 나간다).

- 공용 경로(`SHARED_PATHS`) 레이어에 속한 간선이거나, 양 끝 노드 중 하나가 그 레이어에 속한다.
- 양 끝 노드의 소속 건물(가장 가까운 `SYMBOLIC` 조상)이 다르다. 건물 출입구와 실외 노드를 잇는 간선, 두 건물을 직접 잇는 연결통로가 여기에 해당한다.

```jsonc
GET /api/route?fromNodeId=103&toNodeId=201&mode=SHORTEST
→ 200
{
  "status": "ROUTES_FOUND",
  "summary": null,
  "routes": [
  {
    "mode": "SHORTEST",               // 이 후보를 만들어낸 라우팅 모드
    "summary": {
      "distanceMeters": 177.0,        // 엘리베이터를 제외한 raw weight(미터) 합
      "durationSeconds": 148,         // 예상 이동 시간 (평지 + 계단 + 엘리베이터)
      "floorChanges": 0,              // FLOOR_CHANGE step 수
      "indoorPercent": 47,            // 실내 보행 거리 / 전체 보행 거리 × 100, 반올림
      "elevatorCongested": false,     // 혼잡 시간대에 도착하는 실제 엘리베이터 탑승이 있는지
      "bound": {                      // 경로 전체 바운딩 박스 (클라 지도 auto-fit)
        "minLat": 37.551,    "minLng": 126.92525,
        "maxLat": 37.55175,  "maxLng": 126.9265
      },
      "features": {                   // 선택된 경로상 시설 통과 횟수 (EdgeType에서 파생)
        "stairs": 0, "elevators": 0, "doors": 2, "crosswalks": 0
      }
    },

    // 이 예시는 장소 미매핑 노드다. usedNodeId는 실제 경로 끝점이다
    "from": { "nodeId": 103, "placeId": null, "name": "공학관 101호", "lat": 37.551, "lng": 126.9254,
              "usedNodeId": 103, "entranceName": null, "multiEntrance": false },
    "to":   { "nodeId": 201, "placeId": null, "name": "학생회관 카페", "lat": 37.55175, "lng": 126.9265,
              "usedNodeId": 201, "entranceName": null, "multiEntrance": false },

    // (1) 렌더링용 전체 노드열 — 곡선 포함 모든 점 (점별 메타 보유)
    "polyline": [
      { "lat": 37.551,   "lng": 126.9254,  "floor": "1", "floorOrder": 1, "indoor": true  },
      { "lat": 37.55105, "lng": 126.92525, "floor": "1", "floorOrder": 1, "indoor": true  },
      { "lat": 37.551,   "lng": 126.9257,  "floor": "1", "floorOrder": 1, "indoor": false },
      { "lat": 37.5511,  "lng": 126.9258,  "floor": "0", "floorOrder": 0, "indoor": false },
      { "lat": 37.5514,  "lng": 126.92597, "floor": "0", "floorOrder": 0, "indoor": false },
      { "lat": 37.5517,  "lng": 126.9261,  "floor": "0", "floorOrder": 0, "indoor": false },
      { "lat": 37.5517,  "lng": 126.9262,  "floor": "1", "floorOrder": 1, "indoor": true  },
      { "lat": 37.5517,  "lng": 126.9264,  "floor": "1", "floorOrder": 1, "indoor": true  },
      { "lat": 37.55175, "lng": 126.9265,  "floor": "1", "floorOrder": 1, "indoor": true  }
    ],

    // (2) 지점 이벤트는 0m, 실제 보행은 WALK. 각 step은 지도 context를 보유
    "steps": [
    {
      "type": "DEPART",
      "instruction": "공학관 101호에서 출발합니다",
      "lat": 37.551, "lng": 126.9254, "bearing": 292.8,
      "distanceMeters": 0.0, "durationSeconds": 0,
      "polylineRange": [0, 0],
      "context": {"indoor": true, "buildingNodeId": 1, "buildingName": "공학관", "floor": "1", "floorOrder": 1},
      "road": "공학관 1층 중앙복도", "landmark": null
    },
    {
      "type": "WALK",
      "instruction": "경로를 따라 걸어가세요",
      "lat": 37.551, "lng": 126.9254, "bearing": 292.8,
      "distanceMeters": 54.0, "durationSeconds": 45,
      "polylineRange": [0, 2],
      "context": {"indoor": true, "buildingNodeId": 1, "buildingName": "공학관", "floor": "1", "floorOrder": 1},
      "road": "공학관 1층 중앙복도", "landmark": null
    },
    {
      "type": "EXIT_BUILDING",
      "instruction": "건물 밖으로 나가세요",
      "lat": 37.551, "lng": 126.9257, "bearing": 38.4,
      "distanceMeters": 0.0, "durationSeconds": 0,
      "polylineRange": [2, 2],
      "context": {"indoor": false, "buildingNodeId": null, "buildingName": null, "floor": null, "floorOrder": 0},
      "road": "캠퍼스 보행로", "landmark": null
    },
    {
      "type": "WALK",
      "instruction": "경로를 따라 걸어가세요",
      "lat": 37.551, "lng": 126.9257, "bearing": 38.4,
      "distanceMeters": 85.0, "durationSeconds": 71,
      "polylineRange": [2, 5],
      "context": {"indoor": false, "buildingNodeId": null, "buildingName": null, "floor": null, "floorOrder": 0},
      "road": "캠퍼스 보행로", "landmark": null
    },
    {
      "type": "TURN_RIGHT",
      "instruction": "우회전 후 직진하세요",
      "lat": 37.5517, "lng": 126.9261, "bearing": 90.0,
      "distanceMeters": 0.0, "durationSeconds": 0,
      "polylineRange": [5, 5],
      "context": {"indoor": false, "buildingNodeId": null, "buildingName": null, "floor": null, "floorOrder": 0},
      "road": "캠퍼스 보행로", "landmark": null
    },
    {
      "type": "WALK",
      "instruction": "경로를 따라 걸어가세요",
      "lat": 37.5517, "lng": 126.9261, "bearing": 90.0,
      "distanceMeters": 9.0, "durationSeconds": 8,
      "polylineRange": [5, 6],
      "context": {"indoor": false, "buildingNodeId": null, "buildingName": null, "floor": null, "floorOrder": 0},
      "road": "캠퍼스 보행로", "landmark": null
    },
    {
      "type": "ENTER_BUILDING",
      "instruction": "학생회관 안으로 들어가세요",
      "lat": 37.5517, "lng": 126.9262, "bearing": 90.0,
      "distanceMeters": 0.0, "durationSeconds": 0,
      "polylineRange": [6, 6],
      "context": {"indoor": true, "buildingNodeId": 3, "buildingName": "학생회관", "floor": "1", "floorOrder": 1},
      "road": null, "landmark": null
    },
    {
      "type": "WALK",
      "instruction": "경로를 따라 걸어가세요",
      "lat": 37.5517, "lng": 126.9262, "bearing": 90.0,
      "distanceMeters": 29.0, "durationSeconds": 24,
      "polylineRange": [6, 8],
      "context": {"indoor": true, "buildingNodeId": 3, "buildingName": "학생회관", "floor": "1", "floorOrder": 1},
      "road": null, "landmark": null
    },
    {
      "type": "ARRIVE",
      "instruction": "학생회관 카페에 도착했습니다",
      "lat": 37.55175, "lng": 126.9265, "bearing": 57.8,
      "distanceMeters": 0.0, "durationSeconds": 0,
      "polylineRange": [8, 8],
      "context": {"indoor": true, "buildingNodeId": 3, "buildingName": "학생회관", "floor": "1", "floorOrder": 1},
      "road": "학생회관 1층 복도", "landmark": null
    }
    ]
  }

  // mode를 생략하면 나머지 후보도 같은 구조로 이어진다. 경로 내용은 모드마다 다를 수 있다.
  // { "mode": "INDOOR_PREFERRED", ... }, { "mode": "STAIR_AVOIDANCE", ... }
  ]
}
```

`FLOOR_CHANGE`가 포함된 step은 이런 모양이다(`fromNodeId=414&toNodeId=101&mode=SHORTEST`, 계단으로 3층 → 5층).

```jsonc
{
  "type": "FLOOR_CHANGE",
  "instruction": "계단으로 5층까지 올라가세요",
  "lat": 37.5511, "lng": 126.92535, "bearing": null,
  "distanceMeters": 8.0, "durationSeconds": 32,
  "polylineRange": [0, 2],
  "context": {"indoor": true, "buildingNodeId": 1, "buildingName": "공학관", "floor": "5", "floorOrder": 5},
  "meta": {"fromFloor": "3", "toFloor": "5", "fromFloorOrder": 3, "toFloorOrder": 5, "transport": "STAIR"},
  "road": null, "landmark": null
}
```

장소 기능이 비활성화된 기존 숫자 노드 요청에서 SYMBOLIC을 선택하면 `from`/`to`의 이름·좌표는 **건물**의 것이고 `usedNodeId`만 출입구를 가리킨다(`fromNodeId=1&toNodeId=2`).

```jsonc
"from": { "nodeId": 1, "placeId": null, "name": "공학관", "lat": 37.5511,  "lng": 126.9253,
          "usedNodeId": 13, "entranceName": "3층 연결통로", "multiEntrance": true },
"to":   { "nodeId": 2, "placeId": null, "name": "본관",   "lat": 37.55215, "lng": 126.9252,
          "usedNodeId": 23, "entranceName": "3층 연결통로", "multiEntrance": true }
```

**파라미터**

- 출발: `fromNodeId`(int64) 또는 `fromPlaceId`(UUID) 중 정확히 하나.
- 도착: `toNodeId`(int64) 또는 `toPlaceId`(UUID) 중 정확히 하나. 출발·도착에 서로 다른 식별자 종류를 써도 된다.
- 장소 UUID는 장소 기능 활성화 시 지원하며, 기존 숫자 노드 요청은 유지한다. 출발 시각을 지정하는 새 파라미터는 추가하지 않는다.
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
- **`routes`는 항상 배열**이다. 일반 성공에서 `mode`를 지정하면 길이 1이다. 동일 장소 성공은 모드와 무관하게 빈 배열이므로 `status`를 먼저 확인한다.
- `routes[].from.nodeId` / `to.nodeId`는 모든 원소에서 동일하지만, **`usedNodeId`·`entranceName`은 원소마다 다를 수 있다** — 다중 출입구 장소에서는 모드에 따라 최적 접근점이 갈리기 때문이다([ROUTING.md](ROUTING.md) §4).

아래 `summary` / `from`·`to` / `polyline` / `steps` 설명은 모두 **`routes[]`의 각 원소 안에서** 해석한다.

**필드 의미 — summary**

- `distanceMeters`: 엘리베이터를 제외한 raw weight(미터) 합이다. 계단은 보행 거리에 포함한다.
- `durationSeconds`: 평지 보행 시간(`계단·엘리베이터 제외 weight / 1.2`), 계단 이동 시간, 엘리베이터 탑승 시간을 합산한 뒤 반올림한다. 모드별 배수는 응답 거리·시간에 적용하지 않고 경로 탐색에만 사용한다. 총 시간과 각 step 시간은 각각 반올림하므로 step 시간의 합과 총 시간은 다를 수 있다.
  - 계단 이동 시간은 층 차이를 알면 **이동 층수 × 16초**다. 2층→3층은 16초, 2층→4층은 32초이며 상승·하강에 같은 식을 쓴다. 계단 거리는 저장된 weight를 계속 사용한다. 층별 간선을 합치거나 여러 층을 직접 연결해도 시간은 같고, 별도 대기·문 개폐 시간은 없다. 층을 비교할 수 없거나 층 순서값이 같은 계단은 저장된 거리(m)를 0.8m/s로 나눈다. 12m 계단이면 15초다.
  - 엘리베이터 1회 탑승: **평균 대기 30초 + 탑승 문 개폐 5초 + 하차 문 개폐 5초 + 층간 이동 4초 × 이동 층수**. 2층→5층은 52초, 2층→8층은 64초다. 상승·하강은 같은 식을 쓴다.
  - 이동 층수는 비교 가능한 구간의 `abs(to.floorOrder - from.floorOrder)`를 합산한다. 층별 간선 수가 아니라 층 순서값 차이를 사용하므로 2층→5층을 직접 잇는 간선도 3층 이동으로 계산한다.
  - 대기·문 개폐 40초는 연속 탑승마다 한 번만 부과한다. 중간층 통과에는 추가하지 않으며, 보행 후 다시 타거나 기존 탑승 경계(건물·수단·방향·공용 경로 등)가 바뀌면 다시 부과한다. 층별 간선 소유 레이어만 바뀌는 같은 건물 엘리베이터는 연속 탑승이다.
  - 층을 비교할 수 없는 공용 엘리베이터 구간은 이동 시간을 `weight / 1.2`로 추정한다. 이 경우에도 대기·문 개폐 40초는 포함한다. 혼잡·중간 정차는 별도로 예측하지 않는 고정 추정 모델이다.
- `floorChanges`: 층 이동 안내 횟수, 즉 `steps[]`의 `FLOOR_CHANGE` 개수다. 간선 수가 아니다 — 1층에서 5층까지 계단으로 한 번에 오르면 계단 간선이 여러 개여도 1이다.
- `indoorPercent`: `round(실내 보행 거리 / 전체 보행 거리 × 100)`인 0~100 정수다. 분모는 `distanceMeters`와 같고, 분자는 `edge.is_indoor=true`인 간선의 보행 거리 합이다. 엘리베이터는 양쪽 거리에서 제외하고 계단은 포함한다. 보행 거리가 0이면 0이다. 보행 거리 0인 엘리베이터 경로도 일반 경로일 수 있으므로 이 값으로 동일 장소를 판정하지 않는다.
- `elevatorCongested`: 선택 경로의 실제 엘리베이터 탑승 중 하나라도 도착 예상 시각이 혼잡 구간이면 true다. FLOOR_CHANGE 안내가 생기는 엘리베이터에는 해당 탑승의 `meta.congested`도 제공한다. 엘리베이터가 없으면 false이며 혼잡 여부는 거리·시간·탐색 결과를 바꾸지 않는다.
- `bound`: 전체 polyline을 감싸는 최소/최대 위경도(`{minLat,minLng,maxLat,maxLng}`). 클라이언트 지도 초기 줌/센터링용. (Naver의 `[lng,lat]` 배열 대신 우리 `{lat,lng}` 관례를 따른 객체 형태.)
- `features`: 선택된 경로가 통과한 시설 횟수. `EdgeType`에서 집계 — `stairs`(STAIR), `elevators`(ELEVATOR), `doors`(DOOR 간선 통과 수). `crosswalks`는 `edge.properties.crosswalk==true` 카운트(미모델링 시 0). RAMP(경사로) 및 Naver의 overpass/underpass/escalator/steppingstone은 본 도메인 비대상이라 제외.
  - `doors`는 건물 출입 횟수가 아니다. 실내외 전환은 `edge.is_indoor`가 바뀌는 지점이고 `DOOR` 타입과 항상 일치하지 않는다.
  - `ENTER_BUILDING`/`EXIT_BUILDING` 개수도 실내외 전환 횟수가 아니다. 건물과 실내 공용 구간 사이 경계에서도 생기기 때문이다. 실내외 여부는 `polyline[].indoor`나 `steps[].context.indoor`로 판단한다.

**필드 의미 — from/to**

Naver `summary.ways[]`에 대응하되, 노드 id 기반이라 검색·상세 API와 그대로 이어진다.

- `from.nodeId` / `to.nodeId`: 요청한 숫자 노드 ID다. 장소 UUID만 요청한 끝점은 null이다.
- `placeId`: 해석한 논리적 장소 UUID. 미매핑 노드 또는 장소 기능 비활성화 시 null이다.
- `usedNodeId`: 해당 모드가 실제 사용한 접근 노드. 매핑된 문을 요청하면 같은 장소의 다른 문을 사용할 수 있다. 미매핑 노드는 요청한 물리 노드 하나를 사용한다. 장소에 등록된 건물은 명시적 외부 출입구만 후보로 사용하며 내부 호실 문으로 대체하지 않는다.
- `name` / `lat` / `lng`: 경로 끝점과 구분되는 표시 정보다. 장소는 공통 표시명을 사용하고, 확인된 표시 좌표가 없으면 좌표는 null이다. 실제 경로는 `usedNodeId`와 `polyline`을 따른다.
- `entranceName`: 선택된 장소 접근점의 표시명. 장소 미등록 일반 노드는 null일 수 있다.
- `multiEntrance`: 장소의 명시적 접근점이 2개 이상이면 true다. 장소 비활성화 시 기존 SYMBOLIC 자손 출입구 정책을 따른다.

**필드 의미 — polyline**

- 지도 렌더링용 전체 노드열. 곡선이면 모든 점이 포함됨. 각 점은 `{ lat, lng, floor, floorOrder, indoor }`. 건물 식별자는 점에 넣지 않고 step `context`로만 노출한다.
- `floor`: 그 노드의 층 표기 **문자열**. 숫자 층도 `"1"`처럼 문자열이며, `"B1"`·`"L"` 같은 캠퍼스 표기를 그대로 보존한다. 공용 경로(`SHARED_PATHS`) 레이어에 속한 노드는 `null`이다.
- `floorOrder`: 층의 위아래를 비교하기 위한 정수. `floor` 문자열만으로는 `"B1"`과 `"1"`의 순서를 알 수 없으므로 정렬·비교는 이 값으로 한다. `floor`가 null이면 0인데, 이때 0은 실제 층이나 높이가 아니라 미지정 값이다.
- `indoor`는 **파생 필드**다. 실내/실외는 노드가 아니라 **간선**이 가지므로([DATA_MODEL.md](DATA_MODEL.md) §2), 각 점은 **자신에서 출발하는 간선의 `is_indoor`**를 싣는다. 마지막 점은 직전 값을 복사한다. 따라서 클라이언트는 점 `i`와 `i+1` 사이 선분을 그릴 때 `polyline[i].indoor`를 그대로 스타일로 쓰면 된다([ROUTING.md](ROUTING.md) §5).

**필드 의미 — steps**

- `distanceMeters`: 구간 간선의 보행 거리 합이다. 엘리베이터 간선은 0m로 계산하고 계단은 포함한다. 따라서 엘리베이터 `FLOOR_CHANGE`는 0m이며 보행 거리는 전후 `WALK`에 담긴다.
- `durationSeconds`: 해당 구간의 평지·계단·엘리베이터 이동 시간을 위 summary와 같은 식으로 계산하고 반올림한다. 출발·도착·회전·건물 출입 이벤트는 항상 거리·시간이 0이다.
- `polylineRange = [startIndex, endIndex]`: 이동 구간을 나타내며, 모든 인접 step의 끝 인덱스는 다음 step의 시작 인덱스와 같다. **`DEPART`는 `[0,0]`, `ARRIVE`는 `[마지막,마지막]`**이다. `TURN_*`·`ENTER_BUILDING`·`EXIT_BUILDING`도 `[i,i]`인 지점 이벤트다. 보행 거리는 `WALK`와 계단 `FLOOR_CHANGE`에 담기며 step 거리 합이 총 거리와 일치한다. 엘리베이터 `FLOOR_CHANGE`는 거리가 0이어도 실제 탑승 구간의 range와 시간을 유지한다.
  - 같은 지점의 이벤트 순서는 `DEPART` → `EXIT_BUILDING` → `ENTER_BUILDING` → `TURN_*`이며, 실제 이동이 있으면 이어서 `WALK` 또는 `FLOOR_CHANGE`가 나온다. 목적지에는 `ARRIVE`만 남는다. 이동할 간선이 없는 빈 `WALK`는 생성하지 않는다.
  - 예: 실외 회전은 `WALK` → `TURN_RIGHT`(0m) → `WALK`, 건물 진입은 `WALK` → `ENTER_BUILDING`(0m) → `WALK`로 표현한다. 엘리베이터 하차 즉시 건물을 나가면 `FLOOR_CHANGE` → `EXIT_BUILDING`(0m) → `WALK`다.
- `lat` / `lng`: 이 step이 시작하는 지점. `polyline[polylineRange[0]]`과 **같은 점을 중복해서** 싣는다. 안내 목록·마커만 그릴 때 polyline을 역참조하지 않게 하기 위함이다(Naver `steps[].lng`/`lat` 대응).
- `bearing`: 이 step의 첫 구간 진행 방위. **정북이 0이고 시계 방향으로 증가하는 [0, 360)**이며 소수점 1자리로 반올림된다. 턴 화살표 회전과 지도 heading 정렬용이다(Naver `eye`/`lookAt`이 카메라 위치·시선 두 점으로 주는 정보를 각도 하나로 준다). 회전 step의 값은 **회전을 마친 뒤 향하는 방향**이고, `ARRIVE`는 덮는 구간이 없으므로 **직전 구간의 방위를 복사**한다. 다음 두 경우에는 `null`이다 — 수평 방위가 정의되지 않는데 0.0으로 채우면 "정북"이라는 틀린 신호가 되기 때문이다.
  - 기준 구간(step 첫 구간, `ARRIVE`는 마지막 구간)이 계단·엘리베이터 간선인 경우. `FLOOR_CHANGE`뿐 아니라 같은 지점에서 그 앞에 오는 `[i, i]` step, 계단·엘리베이터로 끝나는 경로의 `ARRIVE`도 해당한다.
  - 출발지 = 목적지라 이동 자체가 없는 경우
- `context`: **이 step 동안 화면에 표시할 지도**. 값은 step 첫 간선(`ARRIVE`는 마지막 간선)으로 정한다. (지도 평면도 에셋 자체는 클라이언트 책임 — 백엔드는 `(buildingNodeId, floor)` 키만 제공한다.)
  - `indoor`: 그 간선의 `is_indoor`. `false`면 실외 기본 지도를 보여 준다.
  - `buildingNodeId` / `buildingName`: 그 간선이 **한 건물 안의 실내 구간**일 때만 값이 있고, 실외 구간과 공용 구간에서는 null이다. 값이 있으면 그 건물의 `floor` 평면도를 오버레이한다. `indoor=true`인데 `buildingNodeId`가 null이면 공용 통로·건물 간 연결통로 같은 실내 공용 구간이다.
  - `floor` / `floorOrder`: step 시작 노드의 층이며, `FLOOR_CHANGE`는 이동 후 도착 층(`meta.toFloor`/`meta.toFloorOrder`)이다. 공용 구간에서는 `null`/`0`이다. 실외 노드끼리 잇는 구간이면 시작 노드의 층(실외 노드는 `"0"`)이 실리지만, `indoor=false`일 때 이 값은 평면도 키가 아니라 참고값이다.
- `road`: 실외 도로명 또는 실내 통로/복도명 (`edge.properties.roadName`/`corridorName`에서 파생, nullable).
- `landmark`: step이 참조하는 랜드마크 POI `{ nodeId?, name, lat, lng }` (`node.properties.landmark` 또는 인접 POI 노드에서 파생, nullable).
- `meta`: `FLOOR_CHANGE`에만 있다. 다른 step에는 키 자체가 없다(`road`·`landmark`는 값이 없어도 null로 나간다).

**StepType enum**

`DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | WALK | ARRIVE`

| type | 생기는 지점 | `instruction` |
|---|---|---|
| `DEPART` | 경로 시작 | "공학관 101호에서 출발합니다". 출발 노드가 출입구면 건물명을 붙인다("공학관 정문에서 출발합니다"). |
| `TURN_LEFT` / `TURN_RIGHT` | 앞뒤 간선이 **둘 다 실외의 수평 이동**이고 꺾이는 각이 45° 이상인 노드. 실내 및 수직 이동 회전은 안내하지 않는다. | "좌회전 후 직진하세요" / "우회전 후 직진하세요" |
| `ENTER_BUILDING` | 건물 안 실내 구간으로 들어갈 때(실외에서, 실내 공용 구간에서 모두). 또는 실외에서 실내 공용 구간으로 들어갈 때 | "학생회관 안으로 들어가세요" / "실내 공용 통로로 이동하세요" |
| `EXIT_BUILDING` | 건물 안 실내 구간에서 실외나 실내 공용 구간으로 나갈 때. 또는 실내 공용 구간에서 실외로 나갈 때 | "건물 밖으로 나가세요" / "A동에서 공용 통로로 이동하세요" / "실외 경로로 이동하세요" |
| `FLOOR_CHANGE` | 계단·엘리베이터 간선 구간의 시작 | "계단으로 5층까지 올라가세요" / "엘리베이터로 B1층까지 내려가세요". 층을 비교할 수 없으면 "계단을 이용하세요" / "엘리베이터를 이용하세요" |
| `WALK` | 출발 후, 층 이동 후, 회전·건물 출입 등 안내 지점 사이의 보행 구간 | "경로를 따라 걸어가세요". 엘리베이터에서 내린 직후이면 "엘리베이터에서 내려 이동하세요" |
| `ARRIVE` | 경로 끝 | "학생회관 카페에 도착했습니다" |

**FLOOR_CHANGE.meta**

```json
{ "fromFloor": "1", "toFloor": "5", "fromFloorOrder": 1, "toFloorOrder": 5, "transport": "ELEVATOR", "congested": true }
```

- `fromFloor` / `toFloor`: 이동 전후 층 표기. 공용 구간의 계단·엘리베이터처럼 건물 층을 비교할 수 없으면 둘 다 null이다.
- `fromFloorOrder` / `toFloorOrder`: 이동 전후 층 순서값. 오르내림 방향은 이 값으로 판정한다. 층을 비교할 수 없으면 둘 다 0이다.
- `transport`: `STAIR` | `ELEVATOR` (해당 구간 Edge.edge_type에서 도출).
- `congested`: `transport="ELEVATOR"`일 때 true/false를 반환한다. `STAIR`에는 키를 생략한다. 일반 보행·지점 이벤트에는 기존처럼 `meta` 자체가 없다. `false`는 시간표 규칙상 비혼잡이며, 필드 생략은 엘리베이터 혼잡 정보의 적용 대상이 아니라는 뜻이다.
- 같은 수단의 계단·엘리베이터 간선이 이어지면 step 하나로 묶는다. 수단·실내 여부·건물·공용 구간 여부·오르내림 방향 중 하나라도 바뀌면 나눈다. **소속 건물이 확인되는 같은 건물 안의 연속 엘리베이터**는 층별 간선의 소유 레이어가 달라도 묶는다. 그 밖의 구간은 소유 레이어가 바뀌면 나눈다. 중간에 보행 간선이 있으면 별개의 탑승이다.
- `FLOOR_CHANGE`의 `polylineRange`·거리·시간은 **층 이동의 시작부터 끝 지점까지**만 포함한다. 계단·엘리베이터 이후 보행은 모두 `WALK`로 분리한다. 끝 지점이 목적지면 곧바로 `ARRIVE`이며 빈 `WALK`를 추가하지 않는다.
- `WALK`는 `meta`가 없고, `context.floor`/`floorOrder`는 보행 시작 층, `bearing`은 첫 보행 구간 방향이다. 공용 구간의 건물·층은 기존 규칙대로 null이다. 실내 회전 안내를 새로 생성하지는 않는다. 지점 이벤트의 지도·방위 정보는 그 지점에서 나가는 간선(ARRIVE는 직전 간선)을 기준으로 유지한다.
- 엘리베이터 경로 예: R동 205호 → 504호는 `DEPART`(0m) → `WALK`(약 13.68m) → `FLOOR_CHANGE`(2층→5층, 0m·52초) → `WALK`(약 37.36m) → `ARRIVE`(0m)다. `summary.distanceMeters`는 약 51.05m, `durationSeconds`는 95초, `floorChanges`는 1이다. 801호 엘리베이터 경로는 총 약 58.16m·112초이며, 엘리베이터 구간은 0m·64초다. 이는 해당 경로의 재현 그래프 기준이며 전체 그래프에서는 시간 비용에 따라 계단 등 다른 경로가 선택될 수 있다. 클라이언트의 step 타입 분기와 아이콘 매핑에 `WALK`를 보행으로 추가해야 한다.
- 건물 안 계단·엘리베이터를 지나도 출발 층과 도착 층의 `floor`가 같으면 `FLOOR_CHANGE`를 만들지 않는다. 공용 구간의 계단·엘리베이터는 층을 비교할 수 없으므로 항상 만든다.

**엘리베이터 혼잡 판정**

- 서버는 요청마다 시계를 한 번 읽고 `Asia/Seoul` 시각을 모든 모드 후보에 공유한다. 요청 시각 또는 동일층의 안내 유무만으로 혼잡을 판정하지 않는다.
- 혼잡 구간은 월~금 `[08:50,09:00)`, `[09:50,10:00)`, …, `[17:50,18:00)`다. 시작은 포함하고 정각 종료는 제외한다. 토·일은 비혼잡이다. 공휴일·방학·건물별 예외 규칙 및 실시간 혼잡 측정은 없다.
- 각 실제 엘리베이터 탑승 시작점의 도착 예상 시각은 요청 기준 시각에 **앞선 모든 구간의 예상 이동 시간**을 더한다. 보행·계단뿐 아니라 앞선 엘리베이터의 대기·문 개폐·탑승 이동도 포함하며 현재 탑승의 대기·이동 시간은 포함하지 않는다.
- 누적 시간은 실제 선택 경로의 `TravelTimePolicy` 계산을 사용한다. 응답에 나온 step별 반올림 시간의 합을 다시 누적하지 않으며, 모드 배수도 적용하지 않는다. 방향을 전환하거나 내려서 다시 타면 별개 탑승으로 판정한다.
- 예를 들어 월요일 08:45 요청 후 첫 탑승까지 350초가 걸리면 08:50:50 도착으로 혼잡이다. 현재 탑승 대기시간 때문에 비혼잡 도착이 혼잡으로 바뀌지는 않는다.
- 혼잡은 안내 표시만 추가한다. 기존 고정 대기시간, 전체 예상 시간, 경로 선택, `usedNodeId`, 후보 순서는 유지한다. 동일 요청 파라미터라도 요청 시각에 따라 새 혼잡 필드는 달라질 수 있다.
- `SAME_PLACE`는 이동 후보가 없으므로 최상위 summary에 새 지표를 추가하지 않는다.

**Naver 길찾기 응답과의 대응** (`naver_map_response_example.json`)

프론트엔드가 naver map API를 쓰므로 Naver 보행 길찾기 응답을 기준으로 본 계약을 점검했다. **결론은 형식 채택이 아니라 필드 보강이다.** naver.maps JS SDK에는 Directions 응답을 그대로 소비하는 API가 없어 클라이언트는 어떤 형식을 받든 `naver.maps.LatLng(lat, lng)` 배열로 변환해야 하고, 오히려 Naver Directions의 `[lng, lat]` 순서는 SDK 생성자와 반대다. 게다가 본 도메인의 핵심인 층·실내·건물 정보는 Naver 스키마에 들어갈 자리가 없다.

| Naver | 본 계약 |
|---|---|
| `summary.distance` / `duration` | `summary.distanceMeters` / `durationSeconds` |
| `summary.bound` `[[lng,lat],[lng,lat]]` | `summary.bound` `{minLat,minLng,maxLat,maxLng}` |
| `summary.stair` / `elevator` / `crosswalk` | `summary.features.{stairs,elevators,crosswalks}` |
| `summary.ways[]` `{lng,lat,name,multiEntrance}` | `from` / `to` (+ `nodeId`·`usedNodeId`로 검색·상세 API와 연결) |
| `summary.option` | `mode` |
| `legs[].steps[].lng` / `lat` | `steps[].lat` / `lng` |
| `steps[].turn`(정수) + `turnDesc` | `steps[].type`(enum) + `instruction` |
| `steps[].eye` / `lookAt` (카메라 두 점) | `steps[].bearing` (각도 하나) |
| `steps[].path` `"lng,lat lng,lat …"` | 루트 단위 `polyline[]` + `steps[].polylineRange` |
| `steps[].poi` | `steps[].landmark` (+ `nodeId`) |
| `steps[].road` | `steps[].road` (실내는 복도명) |
| — | `polyline[].floor`/`floorOrder`/`indoor`, `steps[].context`, `FLOOR_CHANGE.meta`, `summary.floorChanges`/`indoorPercent`/`elevatorCongested` ← 실내 라우팅 고유 |

**의도적으로 채택하지 않은 것**

- `legs[]` 계층과 경유지 — 경유지를 받지 않으므로 계층이 늘 1단이다.
- `option` / `dupOptions` 방식의 **중복 경로 병합** — 위 "중복 병합 안 함" 참조. 후보마다 모드 라벨을 붙여야 한다.
- `stepCount`(걸음 수), `turnInfo`(보조 안내), `junc`(교차로명), `upwa`, `cross`.
- 횡단보도를 독립 step(`turn:8`)으로 만드는 방식 — 현재는 `summary.features.crosswalks` 카운트만 제공한다.
- `overpass`/`underpass`/`escalator`/`steppingstone` 및 RAMP — 본 도메인 비대상.

**에러**

- 미존재 nodeId → 404 + 에러 메시지.
- **모든** 모드에서 경로 없음(연결 안 됨) → 404. 일부 모드만 실패한 경우는 200이며, 성립한 후보만 `routes`에 담긴다.
- **서로 다른 대상** 사이에서 가능한 접근점·경로가 없으면 404다. 같은 유효 장소의 요청은 출입구가 없어도 SAME_PLACE로 성공하며, 존재하지 않는 같은 ID 두 개를 보내는 요청은 404다. 상세 오류 코드는 [장소 모델 API](../docs/PLACE_MODEL_API.md)를 따른다.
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

# step의 lat·lng가 polyline[polylineRange[0]]과 같은 점인지 — 모든 행의 두 열이 같아야 한다
curl -s "http://localhost:8080/api/route?fromNodeId=103&toNodeId=201&mode=SHORTEST" \
  | jq -r '.routes[0] as $r | $r.steps[]
           | "\(.type)\t[\(.lat),\(.lng)]\t[\($r.polyline[.polylineRange[0]].lat),\($r.polyline[.polylineRange[0]].lng)]"'

# bearing — 수직 이동(FLOOR_CHANGE)만 null이어야 한다
curl -s "http://localhost:8080/api/route?fromNodeId=103&toNodeId=101&mode=SHORTEST" \
  | jq -c '.routes[0].steps[] | {type, bearing}'

# from/to의 name·lat·lng가 검색 노드(건물) 기준이고 usedNodeId만 출입구인지
curl -s "http://localhost:8080/api/route?fromNodeId=1&toNodeId=2&mode=SHORTEST" \
  | jq '.routes[0].from, .routes[0].to'
```

## 평면도 기준 꼭짓점 API

프론트엔드가 평면도를 일관된 위치에 표시할 때 사용할 두 기준점을 레이어별로 관리한다.
좌표는 **EPSG:4326 경위도**이며 픽셀 좌표나 경로 그래프의 노드가 아니다.
`FLOOR_PLAN` 레이어를 지원하며 C동·A동뿐 아니라 여러 건물·층 소속을 가진 L/J 합본 도면도 동일한 계약을 사용한다.
`SHARED_PATHS` 레이어에는 기준점을 등록하거나 조회할 수 없다.

### `GET /api/layers/{layerId}/floor-plan-corners`

관리자 키 없이 공개 조회한다. `layerId`는 기존 레이어 식별자다.
등록되지 않은 기존 도면도 `200`을 반환하며 `imageId: null`, `points: []`로 표현한다.
등록된 경우 응답은 다음과 같다.

```json
{
  "layerId": 12,
  "revision": 8,
  "imageId": "46380176-66d8-4b8d-a5c4-121f9fbecc4c",
  "points": [
    { "longitude": 126.925123456789, "latitude": 37.551123456789 },
    { "longitude": 126.926987654321, "latitude": 37.552987654321 }
  ]
}
```

- `points[0]`은 `corner1`, `points[1]`은 `corner2`다. 입력 순서를 그대로 유지하며 좌표를 정렬하거나 바운딩 박스로 바꾸지 않는다.
- 두 점은 도면 위에서 지정한 기준 꼭짓점이다. 각 종류(C동·A동·L/J 합본)의 층별 도면에서는 같은 물리적 특징을 같은 순서로 선택한다. 서버는 건물 유형을 추측하거나 다른 층의 좌표로 덮어쓰지 않는다.
- `revision`은 기준점 전용 버전이 아니라 레이어의 전체 편집 버전이다. 응답의 기준점과 revision은 동일한 DB 스냅샷에서 조회한다.
- 별도로 가져온 그래프 스냅샷보다 revision이 높더라도 클라이언트는 그래프를 다시 읽기 전에 로컬 그래프의 저장 버전만 올려서는 안 된다.

### `POST /api/admin/layers/{layerId}/floor-plan-corners`

관리자 API 키 정책을 따른다(`X-Honggwart-Admin-Key`). 요청은 기존 두 점을 한 번에 교체하는 upsert이며 저장 성공 시 `200`과 GET과 같은 형태의 응답을 반환한다.

```json
{
  "expectedRevision": 7,
  "imageId": "46380176-66d8-4b8d-a5c4-121f9fbecc4c",
  "points": [
    { "longitude": 126.925123456789, "latitude": 37.551123456789 },
    { "longitude": 126.926987654321, "latitude": 37.552987654321 }
  ]
}
```

- 세 필드 모두 필수다. `expectedRevision`은 0 이상의 정수, `imageId`는 현재 레이어에 업로드된 이미지의 UUID다.
- `points`는 null이 아닌 점 정확히 2개를 포함해야 한다. 경도는 `[-180, 180]`, 위도는 `[-90, 90]`의 유한 숫자이며 동일한 두 점은 거절한다. 배정된 점의 순서와 double 정밀도를 보존한다.
- 기존 레이어 쓰기와 동일한 행 잠금 아래 revision을 검사하고 저장 성공 시 1 증가시킨다. 오래된 revision은 저장하지 않고 `409`를 반환한다.
- 일반 GeoJSON 스냅샷 저장은 기준점을 보존한다. 이미지 변환을 저장해도 이미 지정한 지리 좌표를 자동 이동하지 않는다. 도면을 다시 배치한 경우 편집자가 기준점도 다시 지정해야 한다.
- 지정한 이미지를 삭제하면 기준점도 삭제되어 GET은 미등록 상태가 된다. 다른 이미지 삭제는 기준점을 유지한다. 레이어 삭제 시에도 기준점을 함께 삭제한다.
- 기존 레이어 복사는 이미지를 복사하지 않으므로 새 레이어에는 기준점을 복사하지 않는다. 이미지를 업로드한 뒤 새로 지정한다.
- 브라우저 CORS는 기존 관리자 API와 같은 출처 정책(확장 프로그램, 로컬 개발 서버, 지도 편집기)을 사용한다. 공개 조회 경로에는 GET/OPTIONS만 허용한다.

| HTTP | 오류 코드 | 조건 |
|------|-----------|------|
| 400 | `INVALID_PARAMETER` | 필수값 누락, 잘못된 JSON·UUID·좌표·점 개수·중복, 다른 레이어 또는 없는 이미지, `SHARED_PATHS` |
| 401 | `UNAUTHORIZED` | 저장 요청의 관리자 키 누락·불일치(키가 설정된 서버) |
| 404 | `LAYER_NOT_FOUND` | 레이어가 존재하지 않음 |
| 409 | `LAYER_CONFLICT` | 저장 요청의 revision이 현재 값과 다름 |

검증: `FloorPlanCornerApiTest`는 공개 조회/관리자 저장, 정확한 두 점 교체, 층별·합본 레이어 독립성, 스냅샷과 revision 충돌, 이미지·레이어 삭제 및 복사, 입력 오류를 실제 PostgreSQL 마이그레이션과 함께 확인한다. `FloorPlanCornerServiceTest`는 비유한 좌표와 부호만 다른 0 좌표의 중복을 검사한다.

## 참조 (References)

- 라우팅 도메인: [ROUTING.md](ROUTING.md)
- 검색 도메인: [SEARCH.md](SEARCH.md)
- 엔티티: [DATA_MODEL.md](DATA_MODEL.md)
- 인프라(애플리케이션 기동): [INFRASTRUCTURE.md](INFRASTRUCTURE.md)
- 설계 배경: [../DRAFT.md](../DRAFT.md) §4.7, §5.6, §5.7

## 장소 소개 API 추가 (2026-10-20)

`GET /api/buildings/{buildingCode}`, `GET /api/nodes/{nodeId}/place-info`, `GET /api/place-infos?nodeIds=...`가 건물·일반 호실·시설의 소개를 제공한다. 기존 검색·노드 상세·길찾기의 `nodeId`를 유지하며, 일반 호실은 소속 건물 소개를 사용하고 시설은 자체 소개를 사용한다. 소개 공란과 소속 미확인을 구분하고 사진은 포함하지 않는다.

응답·오류·일괄 조회 계약은 [PLACE_INFO_API.md](../docs/PLACE_INFO_API.md), 원본과 검증 후 적재 절차는 [PLACE_CONTENT_IMPORT.md](../docs/PLACE_CONTENT_IMPORT.md)를 따른다. 소개는 그래프 `properties`와 독립된 프로필로 관리한다.
