# ROUTING.md — 길찾기 서비스

## 목표 (Goal)

캠퍼스 그래프를 기동 시 메모리에 적재하고, 사용자가 선택한 모드(`SHORTEST` / `INDOOR_PREFERRED` / `STAIR_AVOIDANCE`)에 따라 최단 경로를 계산한다. 다중 입구를 가진 상징 노드 사이의 라우팅은 가상 노드 기법으로 한 번의 Dijkstra에 처리하며, 경로상의 모든 노드열을 사용자 친화적 step 목록으로 변환한다. 실내 회전 지시는 생성하지 않는다.

## 선행조건 (Prerequisites)

- [DATA_MODEL.md](DATA_MODEL.md) 완료: `Node`/`NodeAlias`/`Edge`/`Facility` 엔티티 존재, 시드 데이터 적재.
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
| `../src/main/java/com/honggwart/map/routing/service/RouteService.java` | 신규 | 진입점: from/to Node + mode → RouteResult 목록 |

## 구현 (Implementation)

### §1. RoutingMode 정의

```java
public enum RoutingMode { SHORTEST, INDOOR_PREFERRED, STAIR_AVOIDANCE }
```

### §2. WeightPolicy — 모드별 가중치 배수

기본 탐색 비용은 평지 간선의 보행 거리 또는 계단·엘리베이터 예상 시간 × 1.2m/s이다. 엘리베이터 비용은 응답의 보행 거리에는 포함하지 않는다. `WeightPolicy.multiplier(EdgeType, RoutingMode)`가 다음 표대로 탐색 배수를 반환한다.

| edge_type    | SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE |
|--------------|----------|------------------|-----------------|
| CORRIDOR     | ×1.0     | ×1.0             | ×1.0            |
| OUTDOOR_PATH | ×1.0     | **×5.0**         | ×1.0            |
| STAIR        | ×1.2     | ×1.2             | **×8.0**        |
| ELEVATOR     | ×1.0     | ×1.0             | ×0.8            |
| DOOR         | ×1.0     | ×1.0             | ×1.0            |

- 시드 데이터로 검증 후 튜닝한다(모드별 배수는 WeightPolicy, 시간 상수는 TravelTimePolicy에서 관리).
- `TravelTimePolicy`는 평지 보행 시간을 `weight / 1.2`로 계산한다. 층 차이를 알면 계단은 **이동 층수×16초**, 엘리베이터는 **탑승마다 30초 대기 + 문 개폐 5초×2 + 이동 층수×4초**다. 이동 층수는 두 끝점의 `floorOrder` 차이의 절댓값이다. 계단은 상승·하강에 같은 식을 쓰며, 층별 간선과 여러 층을 직접 잇는 간선의 시간은 같다. 층을 비교할 수 없거나 층 순서값이 같은 계단은 저장된 거리(m)를 0.8m/s로 나눈다. 12m 계단이면 15초다. 층을 비교할 수 없는 공용 엘리베이터 구간의 이동 시간은 `weight / 1.2`다.
- 계단·엘리베이터 탐색 비용은 위 시간 × 1.2 × 모드 배수다. 계단 2→3층은 16초로 SHORTEST 비용 23.04(16×1.2×1.2), STAIR_AVOIDANCE 비용 153.6(16×1.2×8.0)이며 응답 시간은 모드에 관계없이 16초다. 초와 보행 미터를 그대로 더하지 않는다. 2→5층 연속 탑승은 52초, SHORTEST 비용은 62.4, STAIR_AVOIDANCE 비용은 49.92다. 응답 시간은 모드 할인과 무관하게 52초다.
- 대기·문 개폐 비용은 `Traversal.sameTransportRun`으로 판정한 연속 탑승마다 한 번 부과한다. 안내 생성·예상 시간·탐색이 동일한 경계를 사용한다. 중간층은 통과만 하고 보행/환승/방향 변경 등으로 탑승이 끊기면 다시 부과한다.

### §3. GraphRegistry — 인메모리 그래프

- 애플리케이션 기동 시 `ApplicationRunner`(또는 `@PostConstruct`)에서 `GraphLoader`를 호출해 Node·Edge를 인접 리스트로 적재.
- **`node_type = SYMBOLIC`인 노드는 적재하지 않는다.** 상징 노드는 다른 노드를 묶는 이름표일 뿐 실제로 지나갈 수 있는 지점이 아니다. 적재하면 정문 → T동 → 후문처럼 **상징 노드를 관통하는 가짜 경로**가 생긴다. `GraphLoader`의 노드 조회에 이 조건을 반드시 건다.
- 자료구조: `Map<Long, List<EdgeRef>>` 형태(노드 id → 인접 edge 목록).
- `Edge.bidirectional == true`이면 양방향 모두 등록.
- `reload()` 메서드는 전체 재빌드. 관리자 API에서 노드·간선 변경 트랜잭션 커밋 후 이벤트로 호출(이 호출 트리거는 [API.md](API.md)의 관리자 컨트롤러에서 발생시킨다).
- 캠퍼스 규모(노드 수천 이하)에서 재빌드 비용은 ms~수십 ms.

### §4. Dijkstra — 단일/다중 출발

**출발/도착 노드 집합 산출**

사용자가 검색한 노드 하나로부터 Dijkstra에 넘길 노드 집합을 만든다.

| 검색된 노드 | 노드 집합 |
|-------------|-----------|
| `node_type ≠ SYMBOLIC` (강의실·편의시설 등) | `{ 그 노드 }` — 단일 원소 |
| `node_type = SYMBOLIC` (건물 등) | **자손 중 `node_type = ENTRANCE`인 노드 전체** |

- 폴백: SYMBOLIC인데 ENTRANCE 자손이 하나도 없으면 SYMBOLIC이 아닌 자손 전체를 집합으로 쓴다.
- 이 규칙은 기존 `PlaceEntrance` 집합과 **동일한 결과**를 낸다 — 출입구가 조인 테이블의 행에서 `parent_node_id`를 가진 자식 노드로 바뀌었을 뿐이다.
- 자손 조회는 `parent_node_id`를 따라 재귀(`WITH RECURSIVE` 또는 GraphRegistry 보조 인덱스)한다. Notion의 "T동에 속하는 임의의 노드에 도착"이 이 다중 도착 집합으로 구현된다.
- 집합이 비면 경로 없음으로 처리한다(교외 상점처럼 간선이 없는 노드가 여기 해당).

```
입력:  Set<Long> sources, Set<Long> targets, RoutingMode mode
처리:
  1) 가상 시작 노드 s* 도입. s* → each source ∈ sources 에 weight=0 edge.
  2) 가상 종료 노드 t* 도입. each target ∈ targets → t* 에 weight=0 edge.
  3) s*에서 t*까지 표준 PQ 기반 Dijkstra 실행.
  4) 결과 경로에서 s*, t*를 잘라낸다.
  5) 실제 사용된 source(=경로의 두 번째 노드), target(=경로의 마지막 노드 직전)을 식별해 반환.
출력: List<Long> nodePath, List<Long> edgePath, double totalWeight, Long usedSource, Long usedTarget
```

- `weight`는 `TravelTimePolicy.costWeight(previousTraversal, currentTraversal) * WeightPolicy.multiplier(edge.type, mode)`다. 평지 간선에는 Edge.weight를 쓴다. 계단·엘리베이터에는 위 이동 시간 정책으로 계산한 초를 탐색 비용으로 환산한다.
- 탐색 상태는 `(nodeId, incomingElevatorEdgeId)`다. 보행으로 도착한 상태와 엘리베이터 탑승 중인 상태를 구분하며, 출발지는 탑승 전 상태다. 같은 노드까지 더 싼 보행 경로가 있어도 탑승 중 경로를 버리지 않아 이후 층에서 최적인 경로를 보존한다. 역방향도 실제 진행 방향으로 탑승 경계를 판정한다.
- 가상 노드는 음수 id(예: -1, -2)로 표현하거나 별도 sentinel.
- PriorityQueue 비교는 누적 weight 오름차순.
- **`edgePath`는 실제로 통과한 간선 id 열**이며 길이는 `nodePath.size() - 1`이다. `edgePath[i]`가 `nodePath[i] → nodePath[i+1]` 구간에 사용된 간선이다. 같은 노드 쌍을 잇는 평행 간선(예: 계단과 엘리베이터)이 있을 수 있어 노드열만으로는 통과 간선을 복원할 수 없으므로, 완화(relaxation) 시점에 선택된 간선 id를 함께 기록한다. §5의 실내/실외 판정과 `transport`·`road` 산출이 모두 이 값에 의존한다.

### §5. StepExtractor — 노드열 → 사용자 step

`Dijkstra` 결과(`nodePath` + `edgePath`)에 대해 다음 규칙으로 step을 만든다.

**실내/실외 판정 — 간선 기준**

실내/실외는 **간선이 가진 `edge.is_indoor`가 단일 진실 원천**이다. `node`에는 indoor 여부가 없으므로([DATA_MODEL.md](DATA_MODEL.md) §2), 아래 규칙으로 판정한다.

- **구간의 실내 여부** = `edgePath[i].is_indoor` (노드 `i` → `i+1` 구간).
- **노드에서의 전환 판정** = 그 노드를 사이에 둔 **진입 간선과 진출 간선의 `is_indoor` 비교**. 노드 `i`(0 < i < n-1)의 진입 간선은 `edgePath[i-1]`, 진출 간선은 `edgePath[i]`.
- 경계에 놓인 노드(출입문 등)는 실내·실외 어느 쪽으로도 단정하지 않는다. 그 지점의 의미는 "전환이 일어난다"는 것뿐이다.

**이벤트 표**

| 이벤트 | 트리거 조건 | 생성 step |
|--------|-------------|-----------|
| DEPART | 경로 시작 | "출발합니다" (출발 ENTRANCE 노드의 name 포함) |
| ENTER_BUILDING | 진입 간선 `is_indoor=false` → 진출 간선 `is_indoor=true` | "건물 안으로 들어가세요" |
| EXIT_BUILDING | 진입 간선 `is_indoor=true` → 진출 간선 `is_indoor=false` | "건물 밖으로 나가세요" |
| FLOOR_CHANGE | 계단·엘리베이터 간선의 연속 구간 시작 | "계단으로 {n}층까지 올라가세요" / "엘리베이터로 {n}층까지 내려가세요" — `edge_type`으로 transport 결정. 공용 구간은 층·방향 없이 안내 |
| WALK | 출발 후·층 이동 후·안내 지점 사이의 보행 | "경로를 따라 걸어가세요" / 엘리베이터 직후 "엘리베이터에서 내려 이동하세요" |
| TURN_LEFT | 진입·진출 간선이 **둘 다** `is_indoor=false` && Δ ≤ -τ | "좌회전 후 직진하세요" |
| TURN_RIGHT | 진입·진출 간선이 **둘 다** `is_indoor=false` && Δ ≥ +τ | "우회전 후 직진하세요" |
| ARRIVE | 경로 끝 (목적지 노드) | "{node.display_name}에 도착했습니다" (도착 ENTRANCE 노드의 name 포함) |

**회전 임계값**

- ε = 20° (이하 직진 — 지시 없음)
- τ = 45° (이상 회전 — 좌/우 step 생성)
- ε < |Δ| < τ 구간은 직진으로 흡수.

**실내 회전 무시 규칙**

- 회전이 감지된 노드에서 진입 간선 또는 진출 간선 중 **하나라도 `is_indoor=true`이면** TURN_LEFT/RIGHT step을 **생성하지 않는다**. 실내 복도의 회전은 사용자에게 노출하지 않는다([SPEC_ALIGNMENT.md §5-2](SPEC_ALIGNMENT.md#5-source-간-불일치--확정-설계와의-충돌)에서 미제공으로 확정).
- 즉 회전 step은 **양쪽 간선이 모두 실외의 수평 이동일 때만** 생성된다. 계단·엘리베이터 간선의 평면 방위는 정의되지 않으므로 수직 이동 중간이나 바로 앞뒤에 회전 이벤트를 만들지 않는다. 실내외 경계 노드에서의 회전도 생성하지 않는데, 그 지점은 이미 `ENTER_BUILDING`/`EXIT_BUILDING`으로 안내되므로 회전 지시를 겹쳐 줄 필요가 없다.

**방위각 계산**

`BearingCalculator.bearing(Node from, Node to)`는 Haversine 기반으로 두 좌표 사이 초기 방위각을 라디안/도 단위로 계산한다. 좌표는 단순 lat/lng이므로 위도에 따른 보정을 적용한다.

```
θ1 = bearing(path[i-1], path[i])
θ2 = bearing(path[i],   path[i+1])
Δ  = normalize(θ2 - θ1)    // (-180°, 180°]
```

**run-length 압축**

각 step은 `polylineRange = [startIndex, endIndex]`(경로 노드 인덱스 구간)를 가진다. 직진 구간 내부에 노드가 N개 있어도 step은 1개이며, 그 사이의 노드는 polyline에 그대로 남는다(곡선 처리는 이로써 자연 흡수). step 종류 enum: `DEPART | TURN_LEFT | TURN_RIGHT | ENTER_BUILDING | EXIT_BUILDING | FLOOR_CHANGE | WALK | ARRIVE`.

같은 건물 안에서 같은 방향으로 연속되는 엘리베이터는 층별 간선 소유 레이어가 달라도 하나의 `FLOOR_CHANGE`로 묶는다. 수단·건물·실내 여부·공용 구간 여부·진행 방향이 바뀌거나 보행 구간이 끼면 분리한다. 계단·공용 구간 등은 기존대로 소유 레이어 경계도 유지한다.

출발·도착·회전·건물 출입은 `[i,i]`, 거리·시간 0인 지점 이벤트다. 실제 이동은 `WALK`와 `FLOOR_CHANGE`만 담는다. `FLOOR_CHANGE`는 계단·엘리베이터 이동의 끝 지점에서 끝나고 그 전후 및 이벤트 사이의 보행은 `WALK`로 채운다. 이벤트가 같은 지점에 연달아 있으면 빈 `WALK`를 넣지 않는다. 따라서 모든 step의 range가 빈틈·중복 없이 이어지고 거리 합은 경로 총 거리와 같다.

예: `DEPART` → `WALK` → `FLOOR_CHANGE` → `WALK` → `ARRIVE`. 출발 즉시 엘리베이터에 타면 첫 WALK가 없고, 출발지와 목적지가 같으면 DEPART/ARRIVE만 반환한다.

**step 부가 필드 (API 계약 보강)**

각 step에는 위 `type`/`polylineRange` 외에 [API.md](API.md) §2 계약이 요구하는 다음 필드를 함께 채운다.

| 필드 | 산출 방법 |
|------|-----------|
| `context` `{indoor, buildingNodeId, buildingName, floor}` | `indoor`는 **step이 덮는 첫 간선의 `edge.is_indoor`**로 결정한다(노드가 아니라 간선 기준). `floor`는 step 시작 노드의 `floor`. 건물 정보는 step 시작 노드에서 `parent_node_id`를 거슬러 올라가 **가장 가까운 `node_type = SYMBOLIC` 조상**의 id/name을 사용. 실외면 `indoor=false`이고 건물 필드는 null. 전환 step(ENTER/EXIT/FLOOR_CHANGE) 사이엔 간선의 `is_indoor`가 불변이므로 step당 단일 값이 보장된다. `FLOOR_CHANGE`의 `context.floor`는 도착 층(`meta.toFloor`). |
| `distanceMeters` | step 구간의 `EdgeRef.walkingDistanceMeters()` 합. ELEVATOR는 0m, 나머지는 raw weight(계단 포함)이다. |
| `durationSeconds` | TravelTimePolicy로 구간의 평지·계단·엘리베이터 시간을 합산한 뒤 반올림한다. 엘리베이터는 거리 0m여도 탑승별 대기·문 개폐·층 이동 시간을 포함하며 모드별 배수는 적용하지 않는다. |
| `lat` / `lng` | step 시작 노드(`nodePath[startIndex]`)의 좌표. `polyline[startIndex]`와 같은 점을 중복해 싣는다. |
| `bearing` | `bearing(nodePath[i], nodePath[i+1])`, `i = min(startIndex, n-2)`. 소수점 1자리 반올림. 클램프 때문에 `ARRIVE`는 직전 구간 방위를 복사한다. `edgePath[i]`가 수직 이동 간선(STAIR/ELEVATOR)이거나 경로 노드가 하나뿐이면 **null**. |
| `road` | `edge.properties.roadName`(실외) 또는 `corridorName`(실내) JSONB에서 읽음(없으면 null). |
| `landmark` `{nodeId?, name, lat, lng}` | `node.properties.landmark` 또는 인접 POI 노드에서 파생(없으면 null). |

`bearing`은 반드시 **`nodePath`의 연속한 두 노드**로 계산한다. `EdgeRef`의 `fromNodeId`/`toNodeId`를 쓰면 안 되는데, 양방향 간선의 뒤집힌 사본은 인접 리스트에만 있고 `edgesById`는 정방향 원본을 보관하므로 간선이 가리키는 방향이 실제 진행 방향과 반대일 수 있기 때문이다(§3).

**`polyline[].indoor` 산출**

[API.md](API.md) §2의 `polyline`은 점 배열이지만 `indoor`는 구간의 성질이므로, **각 점은 자신에서 출발하는 간선의 `is_indoor`를 싣는다**.

- `polyline[i].indoor = edgePath[i].is_indoor` (0 ≤ i < n-1)
- 마지막 점 `polyline[n-1].indoor`는 직전 값(`edgePath[n-2].is_indoor`)을 그대로 복사한다.

이 규칙이면 클라이언트가 점 `i`와 `i+1` 사이 선분을 그릴 때 `polyline[i].indoor`를 그대로 스타일로 쓸 수 있다. 노드에는 indoor 정보가 없으므로 이 값은 **파생 필드**이며 저장되지 않는다.

`context`는 "step마다 프론트엔드가 어느 건물·어느 층 실내 평면도를 오버레이할지"를 표현하는 핵심 필드다. 평면도 에셋 자체는 클라이언트 책임이며 백엔드는 `(buildingNodeId, floor)` 키만 내려준다.

### §6. RouteService — 진입점

한 번의 요청으로 **모드별 경로 후보를 여러 개** 만들어 반환한다. 장소 기능 활성화 시 하나의 그래프 스냅샷에서 숫자 노드 ID·장소 UUID의 동일성과 접근점을 해석한다. 동일 장소는 탐색 전에 `SamePlace`로 성공하며, 서로 다른 대상의 접근점 집합으로 모드별 탐색을 수행한다. 상세 계약은 [장소 모델 API](../docs/PLACE_MODEL_API.md)를 따른다. 비활성화 시 기존 숫자 노드 진입점과 자손 출입구 정책을 유지한다.

```
RouteQueryResult route(EndpointReference from, EndpointReference to, Set<RoutingMode> modes):

  [모드 무관 — 1회만 수행]
  1) 끝점 존재·활성 상태와 장소 동일성을 검사한다. 같으면 SamePlace를 반환한다.
     장소에는 명시적 접근점, 미매핑 노드에는 해당 물리 노드 하나를 후보로 사용한다.
     요청 기준 시계를 한 번 읽어 Asia/Seoul 출발 시각을 모든 모드에 공유한다.

  [모드별 반복 — modes가 비어있으면 RoutingMode 전체(선언 순서대로)]
  2) Dijkstra(sources, targets, mode) → 노드 id 경로.
     경로가 없으면 이 모드는 결과에서 제외하고 다음 모드로 넘어간다.
  3) 경로의 각 노드를 GraphRegistry에서 좌표·층·indoor로 매핑 → polyline.
  4) StepExtractor.extract(path) → steps. 실제 탑승마다 앞선 구간의 예상 시간을 누적해
     혼잡을 판정하고, ELEVATOR FLOOR_CHANGE의 meta.congested를 채운다.
  5) usedSource, usedTarget → 실제 접근 노드 usedNodeId.
     from/to에는 요청 식별자, 해석한 placeId, 표시 정보, multiEntrance를 함께 담는다.
     표시 좌표와 실제 선택된 접근점은 구분한다.
  6) summary: 총 보행 거리(엘리베이터를 제외한 raw weight 합, 계단 포함), 예상 이동 시간(TravelTimePolicy의 경로 전체 평지·계단·엘리베이터 시간 합, 반올림),
     층 변경 횟수, 실내 보행 비율(indoorPercent), 하나라도 혼잡 탑승이 있는지(elevatorCongested),
     bound(polyline 점들의 min/max lat·lng), features(경로 edge를 edge_type별로 카운트).
     RouteResult에는 이 후보를 만든 mode를 함께 담는다.

  [마무리]
  7) 결과 목록을 RoutingMode 선언 순서대로 RoutesFound에 담아 반환.
     서로 다른 대상에서 모든 모드가 실패하면 ROUTE_NOT_FOUND(404)다.
```

**설계 메모**

- 반환 순서는 `RoutingMode` **선언 순서**(`SHORTEST` → `INDOOR_PREFERRED` → `STAIR_AVOIDANCE`)를 그대로 따른다. 이 순서가 [API.md](API.md) §2 `routes[]` 계약이자 Figma `chip_option` 배치 순서다.
- **동일 경로가 나와도 병합하지 않는다.** 서로 다른 모드가 같은 노드열을 산출하는 경우는 흔하지만, 클라이언트가 후보마다 모드 라벨을 붙여야 하므로 각각 별도 원소로 남긴다.
- `GraphRegistry`의 인메모리 인접 리스트는 **모드와 무관하게 공유**된다. 모드 차이는 §2 `WeightPolicy`의 배수를 적용하는 시점에만 발생하므로, 그래프 적재는 요청당 0회(기동 시 1회)다.
- 요청당 Dijkstra는 **최대 3회** 실행된다. 비용은 후보 수에 선형으로 비례하므로, 향후 후보를 늘릴 경우 탐색 재사용(양방향/A*)을 검토한다.
- 다중 출입구 장소에서는 모드마다 `usedSource`/`usedTarget`이 달라질 수 있다. 요청한 `nodeId`·`placeId`는 유지하고 `usedNodeId`·`entranceName`은 후보별로 계산한다.

### §6-1. 실내 비율과 엘리베이터 혼잡

#13의 추가 계약이다. 구현·검증 후 배포할 대상이며, 이 문서 자체가 서비스 적용 완료를 보고하지는 않는다. 프론트엔드 인계 명세는 [ROUTE_INDICATORS_API.md](../docs/ROUTE_INDICATORS_API.md)를 따른다.

- 실내 비율은 `round(실내 보행 거리 / 전체 보행 거리 × 100)`이다. 분모는 기존 `summary.distanceMeters`와 같고, 분자는 `indoor=true` 간선의 `walkingDistanceMeters()` 합이다. 엘리베이터는 제외하고 계단은 포함한다. 보행 거리 0이면 0을 반환한다.
- 요청 시계를 한 번만 읽고 서울 시간대로 해석한다. 월~금 `[08:50,09:00)`부터 `[17:50,18:00)`까지 각 10분 구간만 혼잡이다. 토·일은 비혼잡이며 공휴일·방학 예외는 추가하지 않는다.
- 혼잡은 선택 경로의 **실제 탑승 시작점**마다 판정한다. 출발부터 그 지점까지 `TravelTimePolicy`의 예상 이동 시간을 누적한다. 앞선 계단과 앞선 엘리베이터의 대기·문 개폐·이동을 모두 포함한다. 현재 탑승의 대기·이동은 도착 전 누적에 포함하지 않는다.
- step별 `durationSeconds`는 이미 반올림됐으므로 그 합으로 도착 시각을 재계산하지 않는다. 경로 간선의 누적 시간으로 판정해 지점 안내가 분리되어도 경계 시각 결과를 유지한다. 모드별 탐색 배수는 누적 시간에 적용하지 않는다.
- 연속 탑승 구분은 기존 `Traversal.sameTransportRun` 규칙을 따른다. 같은 건물에서 층별 소유 레이어만 바뀌는 중간층 통과는 추가 탑승이 아니다. 하차 후 보행·재탑승, 수단·방향·건물 등 기존 탑승 경계 변화는 새로 판정한다.
- `summary.elevatorCongested`는 실제 탑승별 판정의 OR다. 층 표기 조건 때문에 FLOOR_CHANGE 안내가 생성되지 않는 실제 엘리베이터 구간도 요약 판정에는 포함한다. 안내가 있는 ELEVATOR FLOOR_CHANGE에는 `meta.congested` true/false를 채우고, STAIR에는 해당 키를 생략한다.
- 혼잡은 안내만 추가한다. `Dijkstra`, `WeightPolicy`, 기존 거리·예상 시간·접근점 선택·후보 순서·step 분할은 변경하지 않는다. SAME_PLACE에는 경로 후보가 없고 최상위 0m·0초 요약을 유지한다.

### §7. 응답 DTO

라우팅 응답의 JSON 계약·필드명은 [API.md](API.md) §2 라우팅 응답 계약에 정의된 것을 따른다. 본 영역은 그 DTO를 채우는 데 필요한 도메인 로직만 책임진다. §5의 step 부가 필드(`context`/`distanceMeters`/`durationSeconds`/`lat`/`lng`/`bearing`/`road`/`landmark`)와 §6의 summary 보강(`bound`/`features`/`indoorPercent`/`elevatorCongested`), from/to의 `name`·`lat`·`lng`·`multiEntrance`가 모두 API.md §2 계약과 일치해야 한다.

`RoutesFound.routes`의 각 `RouteResult`가 API.md §2 `routes[]` 원소에 1:1로 대응한다. 컨트롤러는 순서대로 직렬화한다(재정렬·병합 금지). 일반 성공은 최상위 `summary=null`이고 새 지표는 후보의 summary에 있다. `SamePlace`는 HTTP 200, 최상위 summary 0m·0초, `routes=[]`이며 새 지표를 추가하지 않는다. 서로 다른 대상의 경로 없음과 동일 장소 성공을 배열 길이로 혼동하지 않는다.

## 검증 (Verification)

### 단위 테스트

- #13 추가 검증 대상: 실내/실외/혼합·계단·엘리베이터 제외 비율과 반올림, 보행 거리 0, 혼잡 구간 시작·종료·주말·날짜 변경, 앞선 수직 이동 시간 누적, 연속/재탑승, step 반올림 오차, 요청당 시계 1회와 모드 공통 기준.
- `DijkstraTest`: 손으로 만든 5~7노드 그래프에서 최단 경로의 순서·총 가중치 정확성.
- `WeightPolicyTest`: 동일 그래프에서 3가지 모드가 서로 다른 경로(또는 동일한 경로일 경우 가중치 차이)를 선택하는지.
- `StepExtractorTest`:
  - 직선 경로(3개 노드, 회전 없음) → DEPART(0m), WALK(전체 보행), ARRIVE(0m).
  - 실외 좌회전 1회(양쪽 간선 `is_indoor=false`) → TURN_LEFT 1개 + DEPART/ARRIVE.
  - 실내 좌회전 1회(양쪽 간선 `is_indoor=true`) → TURN_LEFT **미생성** (DEPART/ARRIVE만).
  - **경계 회전**: 진입 간선 실외 + 진출 간선 실내에서 Δ ≥ τ → TURN **미생성**, ENTER_BUILDING만 생성.
  - 1층→5층 엘리베이터 → FLOOR_CHANGE.meta.transport=ELEVATOR. 같은 건물의 층별 소유 레이어가 달라도 한 번의 탑승으로 묶임.
  - 계단·엘리베이터 전후 보행 → FLOOR_CHANGE는 층 이동만, WALK는 전후 보행만 포함. 상승·하강·하차 즉시 도착·공용 구간 및 건물 경계 검증.
  - 계단 2→3층 16초, 2→4층 32초. 상승·하강·직행/분할 간선·세 모드의 단계/총 시간, 계단 거리 유지 및 층 정보 없는 구간을 검증.
  - 연속 탑승은 대기·문 개폐 40초를 한 번만 부과. 층별 간선/직행 간선, 환승, 탐색의 탑승 상태 보존, 계단과의 경로 선택, 층 정보 없는 경로를 검증.
  - 엘리베이터는 단계·총 거리에서 제외하되 시간·탐색 비용에는 유지. 엘리베이터만 타는 경로는 총 0m여도 이동 시간과 FLOOR_CHANGE를 반환. 계단 거리는 유지.
  - 완만한 곡선(5개 노드, 각 Δ < τ) → 회전 step 0개, polylineRange로 흡수 확인.
- `SymbolicNodeTest`: **`node_type = SYMBOLIC` 노드가 `GraphRegistry` 인접 리스트에 존재하지 않는지.** 공학관 SYMBOLIC 노드를 경유하는 정문 → 후문 경로가 생성되지 않고, 실제 간선을 따라 도는 경로가 나오는지(0비용 관통 방지). SYMBOLIC 노드를 목적지로 검색했을 때 도착 집합이 ENTRANCE 자손들로 산출되는지, ENTRANCE 자손이 없을 때 폴백이 동작하는지. 간선이 없는 교외 상점 노드를 목적지로 주면 전 모드 실패로 빈 목록이 되는지.
- `EdgeIndoorTest`: 실외 간선 → 실내 간선 전이에서 ENTER_BUILDING, 역방향에서 EXIT_BUILDING이 정확히 1개씩 생성되는지. `polyline[i].indoor`가 `edgePath[i].is_indoor`와 일치하고 마지막 점이 직전 값을 복사하는지. **옥외 계단**(`edge_type=STAIR` && `is_indoor=false`)이 실내로 오분류되지 않는지.
- `BearingCalculatorTest`: 동서남북 4 방향에 대한 방위각 값(0°/90°/180°/270°)이 ±1° 이내.

### 통합 테스트 (Testcontainers)

- #13 추가 검증 대상: ELEVATOR의 `congested` true/false와 STAIR 키 생략, 일반 step의 meta 생략, 후보 summary 필수값·범위, SAME_PLACE 기존 형태, 장소 UUID/숫자 ID·미매핑 호환, 기존 거리·시간·접근점 선택 보존, OpenAPI와 실제 JSON 계약 일치.
- `RouteIntegrationTest`: PG+ES 컨테이너 기동 → 시드 데이터 → `RouteService.route(...)` 직접 호출 → 각 후보의 polyline·steps 검증.
- `MultiRouteTest`: `modes`를 비운 채 호출했을 때 결과가 3개이고 `RoutingMode` 선언 순서와 일치하는지, 각 `RouteResult`가 자신의 `mode`를 보유하는지. 서로 다른 모드가 동일 노드열을 산출해도 **병합되지 않고 2개로 남는지**. 특정 모드만 경로가 없을 때 그 원소만 빠지고 나머지는 정상 반환되는지, 전 모드 실패 시 빈 목록인지.
- `MultiEntranceTest`: 공학관 SYMBOLIC 노드(자식 ENTRANCE 노드 정문/후문/3층 연결통로) → T501호 라우팅 시, 동일한 목적지에 대해 사용된 `usedSource`가 항상 최단 입구 조합과 일치하는지, 출발 ENTRANCE 노드의 name이 응답에 포함되는지. 모드별로 `usedSource`가 갈리는 케이스에서 후보마다 서로 다른 `entranceLabel`이 담기는지.

### 수동 검증
- 시드 그래프에 대해 `RouteService`를 모드 지정 없이 호출했을 때 후보 3개가 나오고, 각 후보의 `summary.distanceMeters`와 `summary.floorChanges`가 모드에 맞게 달라지는지 확인.

## Figma 시안과의 범위 확정

Figma 시안과 본 문서가 어긋나던 3건은 **모두 확정되었다**(2026-07-30). 상세는 [SPEC_ALIGNMENT.md §5](SPEC_ALIGNMENT.md#5-source-간-불일치--확정-설계와의-충돌).

- ✅ **다중 경로 후보 — 수용.** `RouteService`가 모드별 후보를 목록으로 반환한다(§6). 계약은 [API.md](API.md) §2 `routes[]`.
- ✅ **실내 회전 지시 — 미제공으로 확정.** §5 실내 회전 무시 규칙을 그대로 유지한다. `TURN_LEFT`/`TURN_RIGHT`는 진입·진출 간선이 **둘 다 실외**(`edge.is_indoor = false`)일 때만 생성하며, Figma `길 안내_걷기`의 "엘리베이터에서 내려 왼쪽 복도로 30m 이동" 같은 실내 회전 문구는 백엔드가 만들지 않는다. 실내 구간은 층 이동 구간(`FLOOR_CHANGE`), 건물 출입 이벤트(`ENTER_BUILDING`/`EXIT_BUILDING`), 보행 구간(`WALK`), `road`(복도명)·거리로 안내한다.
- ✅ **현재 위치 출발 — 미제공으로 확정.** 출발·도착은 숫자 `nodeId` 또는 활성 장소 UUID로 지정한다. 좌표를 출발점으로 받는 파라미터는 두지 않으며, [../DRAFT.md](../DRAFT.md) §1.1의 실시간 위치 비대상 선언이 유효하다. Figma `marker_user point`에 대응하는 계약은 없다.

경로 요약의 **실내 비율**과 **엘리베이터 혼잡 표시**는 #13의 §6-1 계약으로 구현한다. 소스 대조 문서의 해결 표시는 설계 결정의 완료이며 서비스 배포·검증 완료와 구분한다. 연결통로 표현 등 다른 백로그는 [SPEC_ALIGNMENT.md](SPEC_ALIGNMENT.md)를 따른다.

## 참조 (References)

- 소스 대조 결과: [SPEC_ALIGNMENT.md](SPEC_ALIGNMENT.md)
- 엔티티 정의: [DATA_MODEL.md](DATA_MODEL.md)
- HTTP 계약: [API.md](API.md)
- 그래프 변경 시 호출 트리거: [API.md](API.md)의 관리자 API → `GraphRegistry.reload()`
- 설계 의사결정: [../DRAFT.md](../DRAFT.md) §5
