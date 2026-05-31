# ROUTING.md — 길찾기 서비스

## 목표 (Goal)

캠퍼스 그래프를 기동 시 메모리에 적재하고, 사용자가 선택한 모드(`SHORTEST` / `INDOOR_PREFERRED` / `STAIR_AVOIDANCE`)에 따라 최단 경로를 계산한다. 다중 입구를 가진 Place 사이의 라우팅은 가상 노드 기법으로 한 번의 Dijkstra에 처리하며, 경로상의 모든 노드열을 사용자 친화적 step 목록으로 변환한다. 실내 회전 지시는 생성하지 않는다.

## 선행조건 (Prerequisites)

- [DATA_MODEL.md](DATA_MODEL.md) 완료: `Node`/`Edge`/`Place`/`PlaceEntrance` 엔티티 존재, 시드 데이터 적재.
- [INFRASTRUCTURE.md](INFRASTRUCTURE.md) 완료: 애플리케이션 기동 가능.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| `../src/main/java/com/honggwart/map/routing/service/RoutingMode.java` | 신규 | enum: SHORTEST / INDOOR_PREFERRED / STAIR_AVOIDANCE |
| `../src/main/java/com/honggwart/map/routing/graph/GraphRegistry.java` | 신규 | 인메모리 인접 리스트, 기동·재빌드 |
| `../src/main/java/com/honggwart/map/routing/graph/GraphLoader.java` | 신규 | DB → 인접 리스트 변환 |
| `../src/main/java/com/honggwart/map/routing/algorithm/Dijkstra.java` | 신규 | 우선순위 큐 기반 단일/다중 출발 |
| `../src/main/java/com/honggwart/map/routing/algorithm/WeightPolicy.java` | 신규 | 모드별 edge_type 배수 |
| `../src/main/java/com/honggwart/map/routing/instruction/BearingCalculator.java` | 신규 | Haversine 방위각 |
| `../src/main/java/com/honggwart/map/routing/instruction/StepExtractor.java` | 신규 | 노드열 → step 목록 |
| `../src/main/java/com/honggwart/map/routing/service/RouteService.java` | 신규 | 진입점: from/to Place + mode → RouteResult |

## 구현 (Implementation)

### §1. RoutingMode 정의

```java
public enum RoutingMode { SHORTEST, INDOOR_PREFERRED, STAIR_AVOIDANCE }
```

### §2. WeightPolicy — 모드별 가중치 배수

기본 weight는 미터(거리). `WeightPolicy.multiplier(EdgeType, RoutingMode)`가 다음 표대로 배수를 반환한다.

| edge_type    | SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE |
|--------------|----------|------------------|-----------------|
| CORRIDOR     | ×1.0     | ×1.0             | ×1.0            |
| OUTDOOR_PATH | ×1.0     | **×5.0**         | ×1.0            |
| STAIR        | ×1.2     | ×1.2             | **×8.0**        |
| ELEVATOR     | ×1.0     | ×1.0             | ×0.8            |
| DOOR         | ×1.0     | ×1.0             | ×1.0            |
| RAMP         | ×1.0     | ×1.0             | ×0.9            |

- 시드 데이터로 검증 후 튜닝한다(상수는 한 곳에서 관리).

### §3. GraphRegistry — 인메모리 그래프

- 애플리케이션 기동 시 `ApplicationRunner`(또는 `@PostConstruct`)에서 `GraphLoader`를 호출해 전체 Node·Edge를 인접 리스트로 적재.
- 자료구조: `Map<Long, List<EdgeRef>>` 형태(노드 id → 인접 edge 목록).
- `Edge.bidirectional == true`이면 양방향 모두 등록.
- `reload()` 메서드는 전체 재빌드. 관리자 API에서 노드·간선 변경 트랜잭션 커밋 후 이벤트로 호출(이 호출 트리거는 [API.md](API.md)의 관리자 컨트롤러에서 발생시킨다).
- 캠퍼스 규모(노드 수천 이하)에서 재빌드 비용은 ms~수십 ms.

### §4. Dijkstra — 단일/다중 출발

```
입력:  Set<Long> sources, Set<Long> targets, RoutingMode mode
처리:
  1) 가상 시작 노드 s* 도입. s* → each source ∈ sources 에 weight=0 edge.
  2) 가상 종료 노드 t* 도입. each target ∈ targets → t* 에 weight=0 edge.
  3) s*에서 t*까지 표준 PQ 기반 Dijkstra 실행.
  4) 결과 경로에서 s*, t*를 잘라낸다.
  5) 실제 사용된 source(=경로의 두 번째 노드), target(=경로의 마지막 노드 직전)을 식별해 반환.
출력: List<Long> nodePath, double totalWeight, Long usedSource, Long usedTarget
```

- `weight`는 `Edge.weight * WeightPolicy.multiplier(edge.type, mode)`.
- 가상 노드는 음수 id(예: -1, -2)로 표현하거나 별도 sentinel.
- PriorityQueue 비교는 누적 weight 오름차순.

### §5. StepExtractor — 노드열 → 사용자 step

`Dijkstra` 결과(노드 id 순서 리스트)에 대해 다음 규칙으로 step을 만든다.

**이벤트 표**

| 이벤트 | 트리거 조건 | 생성 step |
|--------|-------------|-----------|
| DEPART | 경로 시작 | "출발합니다" (출발 PlaceEntrance.label 포함) |
| ENTER_BUILDING | 인접 노드의 `is_indoor` false → true | "건물 안으로 들어가세요" |
| EXIT_BUILDING | 인접 노드의 `is_indoor` true → false | "건물 밖으로 나가세요" |
| FLOOR_CHANGE | 인접 노드의 `floor` 변화 | "{n}층까지 {계단/엘리베이터}로 이동하세요" — edge.edge_type으로 transport 결정 |
| TURN_LEFT | 회전 발생 노드의 `is_indoor=false` && Δ ≤ -τ | "좌회전 후 직진하세요" |
| TURN_RIGHT | 회전 발생 노드의 `is_indoor=false` && Δ ≥ +τ | "우회전 후 직진하세요" |
| ARRIVE | 경로 끝 (목적지 노드) | "{place.display_name}에 도착했습니다" (도착 PlaceEntrance.label 포함) |

**회전 임계값**

- ε = 20° (이하 직진 — 지시 없음)
- τ = 45° (이상 회전 — 좌/우 step 생성)
- ε < |Δ| < τ 구간은 직진으로 흡수.

**실내 회전 무시 규칙**

- 회전이 감지된 노드의 `is_indoor=true`이면 TURN_LEFT/RIGHT step을 **생성하지 않는다**. 실내 복도의 회전은 사용자에게 노출하지 않는다.

**방위각 계산**

`BearingCalculator.bearing(Node from, Node to)`는 Haversine 기반으로 두 좌표 사이 초기 방위각을 라디안/도 단위로 계산한다. 좌표는 단순 lat/lng이므로 위도에 따른 보정을 적용한다.

```
θ1 = bearing(path[i-1], path[i])
θ2 = bearing(path[i],   path[i+1])
Δ  = normalize(θ2 - θ1)    // (-180°, 180°]
```

**run-length 압축**

각 step은 `polylineRange = [startIndex, endIndex]`(경로 노드 인덱스 구간)를 가진다. 직진 구간 내부에 노드가 N개 있어도 step은 1개이며, 그 사이의 노드는 polyline에 그대로 남는다(곡선 처리는 이로써 자연 흡수). step 종류 enum: `DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | ARRIVE`.

**step 부가 필드 (API 계약 보강)**

각 step에는 위 `type`/`polylineRange` 외에 [API.md](API.md) §2 계약이 요구하는 다음 필드를 함께 채운다.

| 필드 | 산출 방법 |
|------|-----------|
| `context` `{indoor, buildingPlaceId, buildingName, floor}` | step 시작 노드의 `is_indoor`/`floor`/`place_id`로 결정. `place_id`가 ROOM이면 `parent_place_id`를 거슬러 `kind=BUILDING`인 Place의 id/name을 사용. 실외면 `indoor=false`이고 건물 필드는 null. 전환 step(ENTER/EXIT/FLOOR_CHANGE) 사이엔 context가 불변이므로 step당 단일 값이 보장된다. `FLOOR_CHANGE`의 `context.floor`는 도착 층(`meta.toFloor`). |
| `distanceMeters` / `durationSeconds` | step의 `polylineRange` 구간 edge `weight`(=거리) 합, 시간은 거리/1.2 m/s. |
| `road` | `edge.properties.roadName`(실외) 또는 `corridorName`(실내) JSONB에서 읽음(없으면 null). |
| `landmark` `{placeId?, name, lat, lng}` | `node.properties.landmark` 또는 인접 POI Place에서 파생(없으면 null). |

`context`는 "step마다 프론트엔드가 어느 건물·어느 층 실내 평면도를 오버레이할지"를 표현하는 핵심 필드다. 평면도 에셋 자체는 클라이언트 책임이며 백엔드는 `(buildingPlaceId, floor)` 키만 내려준다.

### §6. RouteService — 진입점

```
RouteResult route(long fromPlaceId, long toPlaceId, RoutingMode mode):
  1) Place 두 개 조회. 각각의 PlaceEntrance 목록에서 node_id 집합을 추출.
  2) Dijkstra(sources, targets, mode) → 노드 id 경로.
  3) 경로의 각 노드를 GraphRegistry에서 좌표·층·indoor로 매핑 → polyline.
  4) StepExtractor.extract(path) → steps.
  5) usedSource, usedTarget로 from/to PlaceEntrance.label 식별 → 응답에 포함.
     각 Place의 PlaceEntrance가 2개 이상이면 from/to.multiEntrance = true.
  6) summary: 총 거리(미터, 가중치 적용 전 raw weight 합), 추정 시간(거리/평균 보행 속도, 1차는 1.2 m/s),
     층 변경 횟수, bound(polyline 점들의 min/max lat·lng), features(경로 edge를 edge_type별로 카운트).
```

### §7. 응답 DTO

라우팅 응답의 JSON 계약·필드명은 [API.md](API.md) §2 라우팅 응답 계약에 정의된 것을 따른다. 본 영역은 그 DTO를 채우는 데 필요한 도메인 로직만 책임진다. §5의 step 부가 필드(`context`/`distanceMeters`/`durationSeconds`/`road`/`landmark`)와 §6의 summary 보강(`bound`/`features`), from/to의 `multiEntrance`가 모두 API.md §2 계약과 일치해야 한다.

## 검증 (Verification)

### 단위 테스트
- `DijkstraTest`: 손으로 만든 5~7노드 그래프에서 최단 경로의 순서·총 가중치 정확성.
- `WeightPolicyTest`: 동일 그래프에서 3가지 모드가 서로 다른 경로(또는 동일한 경로일 경우 가중치 차이)를 선택하는지.
- `StepExtractorTest`:
  - 직선 경로(3개 노드, 회전 없음) → step 2개 (DEPART, ARRIVE).
  - 실외 좌회전 1회 → TURN_LEFT 1개 + DEPART/ARRIVE.
  - 실내 좌회전 1회 → TURN_LEFT **미생성** (DEPART/ARRIVE만).
  - 1층→5층 엘리베이터 → FLOOR_CHANGE.meta.transport=ELEVATOR.
  - 완만한 곡선(5개 노드, 각 Δ < τ) → 회전 step 0개, polylineRange로 흡수 확인.
- `BearingCalculatorTest`: 동서남북 4 방향에 대한 방위각 값(0°/90°/180°/270°)이 ±1° 이내.

### 통합 테스트 (Testcontainers)
- `RouteIntegrationTest`: PG+ES 컨테이너 기동 → 시드 데이터 → `RouteService.route(...)` 직접 호출 → polyline·steps 검증.
- `MultiEntranceTest`: 공학관(정문/후문/3층 연결통로) → T501호 라우팅 시, 동일한 목적지에 대해 사용된 `usedSource`가 항상 최단 입구 조합과 일치하는지, 출발 PlaceEntrance.label이 응답에 포함되는지.

### 수동 검증
- 시드 그래프에 대해 `RouteService`를 3가지 모드로 호출했을 때 `summary.distanceMeters`와 `summary.floorChanges`가 모드에 맞게 달라지는지 확인.

## 참조 (References)

- 엔티티 정의: [DATA_MODEL.md](DATA_MODEL.md)
- HTTP 계약: [API.md](API.md)
- 그래프 변경 시 호출 트리거: [API.md](API.md)의 관리자 API → `GraphRegistry.reload()`
- 설계 의사결정: [../DRAFT.md](../DRAFT.md) §5
