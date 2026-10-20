# 복층 호실과 층별 출입구

[#30](https://github.com/HongGwart/Backend/issues/30). 하나의 호실이 여러 층에 걸쳐 있고 각 층에 문이 있으면, 검수한 문들을 같은 ROOM `placeId`로 연결한다. 실제로 같은 호실인지 확인하는 일과 이를 표현할 수 있는 스키마를 제공하는 일은 구분한다. V10은 장소를 자동 병합하거나 물리 그래프를 변경하지 않는다.

## 저장 모델

| 데이터 | 의미 |
| --- | --- |
| `place.id` | 논리적 호실의 UUID. 여러 층의 문이 공유 |
| `place.building_place_id`, `room_number` | 소속 건물과 호실 번호 |
| `place.legacy_node_id` | 고정 대표 출입구. 기존 숫자 ID API와의 호환용 |
| ROOM의 `place.floor`, `floor_order` | 대표 출입구의 층과 층 순서. 호실의 유일한 층이라는 뜻이 아님 |
| `place_node` | 검수한 호실과 각 문을 연결. 한 노드는 한 장소에만 속함 |
| `node.floor`, `floor_order`, 좌표, `layer_id` | 각 문이 실제로 위치하는 층·위치·도면 |
| `edge` | 실제 통행 연결. 장소 소속만으로 문 사이 간선을 생성하지 않음 |

```mermaid
flowchart LR
  P["ROOM · 같은 UUID"] -->|ROOM_DOOR / primary| N1["문 A · 1층 · nodeId A"]
  P -->|ROOM_DOOR| NB["문 B · B1층 · nodeId B"]
  N1 --- C1["1층 복도"]
  NB --- CB["B1층 복도"]
```

문 A와 문 B를 잇는 화살표는 없다. 같은 호실은 검색·목적지의 동일성을 뜻하며 통과 가능한 층간 통로나 실내 이동 거리를 뜻하지 않는다. 실제 통행 연결이 필요하면 별도의 검수한 그래프 데이터로 표현해야 한다.

층 목록을 별도 배열 컬럼이나 중복 테이블에 저장하지 않는다. 기존 `place → place_node → node` 관계에서 실제 접근 가능한 층을 도출한다. 문 추가·삭제 후 층 목록이 별도로 남아 불일치하는 문제를 피한다. 문이 없는 중간층이나 호실이 차지하는 전체 층 범위는 이 모델로 추정하지 않는다.

## DB 무결성

`V10__multifloor_room_places.sql`이 V9의 deferred 검증 함수를 교체한다. 기존 V9 파일과 checksum은 유지한다.

- ROOM의 모든 문은 `POI` 타입, `ROOM_DOOR` 역할이며 같은 건물·호실 번호여야 한다.
- ROOM의 대표 노드만 `place.floor/floor_order`와 일치하면 된다. 다른 문은 다른 층에 있을 수 있다.
- 같은 ROOM 안에서 동일한 `floor` 표기를 쓰는 문들은 동일한 `floor_order`를 가져야 한다. 복층 지원으로 같은 층의 순서 충돌까지 허용하지 않는다.
- 활성 장소에는 같은 장소 소속의 대표 문이 정확히 하나 필요하다.
- 대표 문 변경 시 `legacy_node_id`, primary, 대표 층을 같은 트랜잭션에서 일치시켜야 한다.
- 하나의 물리 노드를 두 장소에 배정할 수 없다. 이전 소유 장소를 변경 목록에 포함하지 않고 문을 가져올 수 없다.
- FACILITY/POI의 기존 건물·층 제약과 BUILDING 앵커·시설 프로필 제약은 유지한다.
- 호실 번호나 이름으로 장소를 자동 병합하지 않는다. 서로 다른 층에 번호가 같은 별개 방도 존재할 수 있다.

## 조회와 프런트엔드 계약

`GET /api/places/{placeId}` 및 배치 `GET /api/places?placeIds=...`에 `accessFloors`를 추가한다.

```json
{
  "floor": "1",
  "floorOrder": 1,
  "accessFloors": [
    {"floor": "B1", "floorOrder": -1},
    {"floor": "1", "floorOrder": 1}
  ]
}
```

이 예시는 접근 가능한 층이 B1과 1층이고 대표 문은 1층인 경우다. 목록은 실제 접근점의 `(floor, floorOrder)`를 중복 제거하고 `floorOrder`, `floor` 순으로 정렬한다. 건물 앵커는 제외하며, 접근점이 없는 장소는 빈 배열이다. 임의 층 이름을 숫자로 변환하지 않는다.

도면의 층과 대조할 때는 `buildingPlaceId`·호실 정보를 확인한 뒤 `accessFloors` 또는 `entrances[].floor/floorOrder`를 사용한다. 대표 `floor`만으로 후보를 제외하면 복층 호실을 놓친다. 층·번호 일치만으로 동일성을 확정하지 않으며 후보가 불확실하면 명시적 선택을 유지한다.

`GET /api/nodes/{nodeId}` 및 `/api/nodes/{nodeId}/place-info`, `/api/place-infos?nodeIds=...`의 `floor/floorOrder`는 요청한 문 자체의 층이다. 같은 장소에 속한 다른 층의 문을 배치 조회해도 각 입력 노드의 층을 유지한다. 장소 상세에 포함한 `placeInfo`는 기존처럼 대표 노드 기준이다.

검색은 같은 `placeId`당 한 건이며 `entranceCount`는 모든 층의 문을 센다. 길찾기는 모든 등록 출입구를 후보로 사용하고 실제 선택한 문을 `usedNodeId`로 반환한다. 등록된 문을 `fromNodeId`/`toNodeId`로 요청해도 기존 계약대로 장소 전체를 선택한다. 특정 문을 강제로 고정하는 새 API는 이번 변경에 포함하지 않는다.

같은 호실의 서로 다른 층 문끼리 요청하면 기존 계약인 `SAME_PLACE`다. 이는 **장소가 같다**는 뜻이며 두 문 사이 실제 이동 시간이 0이라는 계산 결과가 아니다. 서로 다른 두 복도가 이 호실의 문에 각각 연결돼 있어도 실제 층간 간선이 없으면 복도 간 경로는 없다.

## 기존 장소를 합치는 절차

1. V10과 새 API를 배포하고 `/api/admin/places/migration/diagnostics`를 조회한다.
2. `crossFloorRoomCandidates`의 같은 건물·번호 후보를 도면 등으로 검수한다. `mapped_as_one_room=false`만으로 병합을 결정하지 않는다. 이 목록은 `pendingReview` 및 `mappingReadyForActivation` 판정에 자동 추가되지 않는다.
3. 유지할 장소 UUID와 대표 문을 명시한다. 대표 층은 그 문과 일치시킨다.
4. 유지할 장소에 전체 문을 지정하고, 비워지는 기존 장소는 같은 changeset에서 `ARCHIVED`, 빈 `members`로 변경한다. 관련 장소의 현재 version과 모든 관련 층 레이어 revision을 지정한다. 기존 별칭도 필요한 값들을 명시한다.
5. 검수 근거 `reviewEvidence`를 포함한 manifest를 `preview` 후 같은 원본으로 `apply`한다. preview는 DB·레이어 변경을 롤백하고 검색·그래프 갱신을 발행하지 않는다.
6. 상세/배치의 `accessFloors`, 물리 문의 층, 검색 한 건, 실제 경로의 `usedNodeId`를 확인한다. 검색·그래프 동기화 실패는 기존 운영 API로 확인하고 복구한다.

보관한 이전 UUID는 자동 redirect하지 않는다. 해당 UUID의 상세는 ARCHIVED를 반환하며 길찾기는 `PLACE_INACTIVE`다. 프런트엔드에 저장한 장소 선택·캐시는 재조회 또는 재선택해야 한다. 실제 서비스의 T동 011호도 물리적으로 하나의 호실인지 검수하기 전에는 합치지 않는다.

V10 자체는 데이터 변경이 없지만, 복층 매핑을 적용한 DB는 V9의 같은 층 제약과 호환되지 않는다. 구버전으로 되돌리려면 먼저 영향받는 매핑과 소비 클라이언트를 검토한다. Flyway 이력 수정이나 V9 재실행으로 되돌리지 않는다.

## 검증

- `MultiFloorRoomMigrationTest`: V9 데이터를 V10으로 올려 UUID·노드·간선·멤버십 보존 및 직접 SQL 제약 검증.
- `PlaceModelIntegrationTest`: 여러 층·여러 문 조회, 배치, 층 목록 중복 제거·정렬, 문 삭제 후 갱신.
- `PlaceMappingServiceTest`: 층별 레이어 revision, 복층 검수 후보, preview 롤백, apply 후 실제 그래프 보존.
- `PlaceWorkspaceLifecycleTest`: 복층 호실의 한 층만 복사할 때 해당 문의 새 장소 생성, 대표 층 삭제 시 다른 층의 문을 명시적으로 대표로 전환하고 관련 레이어 revision 갱신.
- `MultiFloorRoomApiTest`: 임시 PostgreSQL·Elasticsearch와 실제 HTTP 서버에서 생성 → 소속 충돌 거부 → preview → 명시적 병합 → 검색·상세·소개 → 각 층 출발/도착 경로 → SAME_PLACE 및 가상 층간 통로 부재를 검증한다.

2026-10-21 로컬 검증: 최신 `develop`의 `adca052`에서 분기하여 Java 21로 `bash ./gradlew test`를 실행했다. 68개 클래스, 527개 테스트가 실패·오류·스킵 없이 통과했다. 이어서 `bash ./gradlew build`로 배포용 JAR 빌드도 성공했다. 이 결과는 임시 컨테이너의 합성 데이터에 대한 백엔드 검증이며, 배포 DB의 실제 호실 병합이나 프런트엔드 UI 적용을 의미하지 않는다.
