# 장소·다중 출입구 API 인계

#24의 장소 모델, #21의 장소 단위 검색, #23의 동일 장소 길찾기를 함께 구현한다. 프론트엔드 변경은 포함하지 않는다. UUID `placeId`는 논리적 건물·호실·시설이고 숫자 `nodeId`는 실제 지도 노드다. 한 장소의 여러 문은 서로 다른 `nodeId`를 유지한다.

## 활성화 상태

`PLACE_MODEL_ENABLED`의 기본값은 `false`다. 코드 배포만으로 기존 호실을 자동 병합하거나 검색·길찾기를 전환하지 않는다. 검수 manifest 적용, 새 색인 검증, 그래프 재적재를 거쳐 `true`로 기동한다. [전환 절차](PLACE_MODEL_MIGRATION.md)를 따른다.

- 새 장소 조회·관리·검수 API는 플래그가 꺼져 있어도 사용 가능하다.
- 기존 소개 API는 이미 매핑한 장소의 공통 소개를 읽는다. 일반 호실은 건물 소개, 시설은 자체 소개를 사용하며 공란은 `null`이다.
- 장소 검색·장소 길찾기·신규 POI의 자동 단일 장소 생성은 플래그 활성화 후 동작한다.
- 장소 검색이 활성화돼도 미확정 검색 대상은 기존 `nodeId`와 `placeId=null`로 반환한다. 미확정 노드를 임의로 장소에 연결하지 않는다.
- 매핑된 노드의 편집·삭제 보호는 플래그와 관계없이 적용한다.
- 활성화 전 `/api/route`에 장소 UUID를 보내면 400이다. 기존 숫자 ID 요청은 이전 길찾기를 사용한다.

## 검색과 상세

### `GET /api/search/autocomplete?q=T501&limit=10`

활성화하면 검수된 같은 장소는 한 건으로 반환하고, 장소에 연결되지 않은 검색 가능 노드는 물리 노드별로 반환한다. `limit`는 두 종류를 합친 최종 항목 수다. 같은 이름이나 호수의 별개 장소·미확정 노드는 합치지 않는다. 이번 검색 보존 보완은 기존 응답 스키마를 바꾸지 않으며 필드는 다음과 같다.

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `nodeId` | int64 | 장소의 고정 대표 노드 ID. 미매핑 결과는 원래 물리 노드 ID |
| `displayName` | string | 장소 표시명. 미매핑 결과는 기존 노드 표시명 |
| `nodeType` | string | 대표 물리 노드의 기존 타입. `placeKind`와 구분 |
| `category` | string 또는 null | 시설의 공통 카테고리 |
| `placeId` | UUID 또는 null | 매핑된 장소 결과는 UUID. 미매핑 결과와 이전 검색에서는 null |
| `placeKind` | string 또는 null | `BUILDING`, `ROOM`, `FACILITY`, `POI`. 미매핑 결과에서는 null |
| `entranceCount` | integer 또는 null | 실제 접근점 수. 건물 앵커 제외. 미매핑 결과에서는 null |

기존 건물명·건물 별칭·호실번호 조합과 문 별칭을 유지한다. 같은 토큰이 여러 문에 반복되어도 한 번만 색인한다. 자동 초성 생성 기능을 새로 추가하지는 않으며 기존에 등록한 초성 별칭은 유지한다.

검색 서비스는 검색어의 앞뒤 공백을 제거하고 연속 공백 축소, NFC 정규화, 소문자 변환을 적용한다. 저장된 표기에 대한 완전 일치(4점), 건물 이름·별칭 앞부분 일치(3점), 기타 장소·호실 표기 앞부분 일치(2점), 기존 형태소 일치(1점) 순서로 검색한다. 여러 조건에 걸려도 가장 높은 점수만 사용한다. 예를 들어 `인문사회`는 A·B·C·D동을 소속 호실보다 먼저, `제4공학`은 T동을 먼저 반환한다. 별칭은 해당 환경의 DB와 ES에 등록·동기화되어 있어야 한다.

장소 결과와 미매핑 노드 결과를 이 공통 점수 내림차순으로 합친다. 동점이면 장소 결과를 먼저 배치하고 장소 UUID, 물리 노드 ID 오름차순으로 순서를 고정한다. 각 색인 질의에 현재 DB의 검색 가능 여부와 소속 필터를 먼저 적용한다. 숨기거나 보관한 장소라도 소속이 유지되는 문은 미매핑 결과로 다시 노출하지 않으며, 매핑된 문이 노드 검색 결과에 중복되지 않는다. 기존 노드 전용 검색도 같은 점수 순서를 사용하며 동점은 nodeId 오름차순이다.

### `GET /api/places/{placeId}`

장소의 `placeId`, `kind`, `displayName`, `buildingPlaceId`, `floor`, `floorOrder`, `roomNumber`, `status`, `searchable`, `legacyNodeId`, `version`, `aliases`, `entrances`, `accessFloors`, `placeInfo`, `facility`를 반환한다.

- `status`: `ACTIVE` 또는 `ARCHIVED`.
- ROOM의 `floor/floorOrder`: 대표 출입구의 층. V10부터 같은 호실의 다른 문은 다른 층에 있을 수 있다.
- `accessFloors`: 실제 접근점의 `{floor, floorOrder}`를 중복 제거하고 `floorOrder`, `floor` 순으로 정렬한 목록. 건물 앵커는 제외하며 문이 없으면 `[]`다. 도면 층과 대조할 때 대표 층 대신 이 목록 또는 `entrances`의 실제 층을 사용한다. [복층 호실 모델과 전환](MULTIFLOOR_ROOMS.md)을 따른다.
- `entrances`: 실제 접근점만 포함. 각 항목은 `nodeId`, `role`, `primary`, `name`, `lat`, `lng`, `floor`, `floorOrder`, `nodeType`, `layerId`를 갖는다.
- `role`: `BUILDING_ENTRANCE`, `ROOM_DOOR`, `FACILITY_ACCESS`, `POI_ACCESS`. 건물의 `BUILDING_ANCHOR`는 이 목록에서 제외한다.
- `legacyNodeId`: 기존 API용 대표 ID. 건물은 기존 상징 노드다. 마지막 문을 삭제하고 보관한 장소는 null일 수 있다.
- `primary`: 대표 접근점 표기다. 최단경로는 이 문으로 고정되지 않는다. 건물 앵커를 기존 대표로만 지정한 경우 실제 문 목록에 `primary=true`가 없을 수 있다.
- `placeInfo`: 기존 노드 소개 응답 구조에 `placeId`를 더한 객체. 대표 노드가 없는 보관 장소는 null이다.
- `facility`: 시설의 공통 카테고리·교내 여부·소개·운영시간과 호환용 시설 ID. 자료가 없으면 null이다. 보관해도 저장한 시설 소개는 유지된다.

### `GET /api/places?placeIds={uuid1},{uuid2}`

최대 100개. 최초 입력 순서로 중복을 제거한다.

```json
{"items": [], "missingPlaceIds": ["00000000-0000-0000-0000-000000000001"]}
```

### `GET /api/facilities?category=CAFE`

#32의 [편의시설 목록 API](FACILITY_LIST_API.md)는 `category` 생략 시 전체, 지정 시 해당 카테고리의 활성·검색 가능한 시설을 장소당 한 건씩 반환한다. `PLACE_MODEL_ENABLED`와 관계없이 장소·시설 프로필을 조회하며, 교내·교외를 모두 포함한다. 파라미터 검증·nullable 필드·정렬은 전용 문서를 따른다. 코드 계약이며 실제 배포 상태는 별도 확인한다.

### 기존 API 호환

`GET /api/nodes/{nodeId}`는 요청한 `nodeId`와 물리 `nodeType`을 유지한다. 활성화하면 `placeId`를 추가하고 `entrances`에 해당 장소의 모든 문을 반환한다. 문 항목에 역할·좌표·층을 추가하며 기존 필드 `isPrimary`를 유지한다. 새 장소 API의 `primary`와 필드명이 다름에 유의한다.

`GET /api/buildings/{buildingCode}`, `GET /api/nodes/{nodeId}/place-info`, `GET /api/place-infos?nodeIds=...`는 기존 계약을 유지하고 응답에 `placeId`를 추가한다. 서로 다른 문을 입력한 노드 배치는 같은 장소여도 입력 노드별 응답을 유지한다. 시설 자체 소개가 없으면 건물 소개로 대체하지 않는다. 새 시설에 기존 `facility` 행이 없으면 호환용 `facilityId`는 null일 수 있다.

ROOM의 노드 상세·소개 및 노드별 소개 배치에 있는 `floor/floorOrder`는 요청한 물리 문의 실제 층이다. 장소 상세의 중첩 `placeInfo`는 대표 문을 기준으로 한다.

## 길찾기

### `GET /api/route`

끝점마다 정확히 하나의 식별자를 보낸다. 두 종류를 섞어도 된다.

| 끝점 | 선택 1 | 선택 2 |
| --- | --- | --- |
| 출발 | `fromPlaceId={UUID}` | `fromNodeId={int64}` |
| 도착 | `toPlaceId={UUID}` | `toNodeId={int64}` |

`mode`는 기존 `SHORTEST`, `INDOOR_PREFERRED`, `STAIR_AVOIDANCE` 중 하나다. 생략하면 세 모드를 계산한다.

매핑한 문 ID는 소속 장소를 선택한 것으로 해석한다. 예를 들어 T501 문 635를 요청해도 같은 장소의 636이 실제 최단경로 출입구가 될 수 있다. 아직 매핑되지 않은 POI·출입구·일반 경유점·층간 연결점은 기존 숫자 ID로 요청하여 해당 물리 노드 하나를 사용한다. 건물은 직접 등록한 외부 출입구만 후보로 사용하며 내부 호실 문으로 대체하지 않는다.

동일 장소는 HTTP 200이다.

```json
{
  "status": "SAME_PLACE",
  "summary": {"distanceMeters": 0, "durationSeconds": 0},
  "routes": []
}
```

이때 지도 경로선·안내 단계·출입구·영역은 없다. 모드 하나를 요청해도 같은 계약이다. 출입구가 없는 같은 건물도 성공한다. 같은 미존재 ID를 두 번 보내는 것은 404다.

서로 다른 장소의 성공 응답은 `status: "ROUTES_FOUND"`, `summary: null`, 기존 구조의 `routes[]`다. 거리·시간은 각 모드 후보의 `summary`에 있다. 다른 층의 엘리베이터 이동은 보행 거리만 0일 수 있으며 `SAME_PLACE`가 아니다.

#13의 후보별 `summary.indoorPercent`, `summary.elevatorCongested` 및 엘리베이터 `meta.congested` 추가는 [라우팅 지표 API](ROUTE_INDICATORS_API.md)를 따른다. 구현·검증 후 배포할 추가 계약이며, 기존 식별자·SAME_PLACE·최상위 summary 계약은 유지한다. 이 추가 기능에 DB 매핑·적재·재색인은 필요하지 않다.

각 경로의 `from`과 `to`에서:

- `nodeId`: 요청한 숫자 ID. 장소 UUID로 요청했다면 null.
- `placeId`: 해석한 장소 UUID. 미매핑 노드이면 null.
- `usedNodeId`: 해당 모드에서 실제 선택한 문/노드.
- `name`, `lat`, `lng`: 표시 정보. 확인된 표시 좌표가 없으면 좌표는 null. 건물 앵커의 `(0,0)`을 실제 좌표로 사용하지 않는다.
- `multiEntrance`: 명시적 접근점이 두 개 이상인지 여부.

## 관리자 변경과 편집 v3

관리자 API는 기존 `adminApiKey` 인증을 사용한다.

`POST /api/admin/places/changes`는 `{ "changes": { "places": [...] }, "expectedLayerRevisions": { "3": 10 } }`를 받는다. 생성은 클라이언트가 만든 UUID와 `expectedVersion: null`, 수정은 현재 장소 `version`을 지정한다. 장소 한 항목의 필드는 다음과 같다.

```json
{
  "id": "00000000-0000-0000-0000-000000000101",
  "expectedVersion": null,
  "kind": "ROOM",
  "displayName": "T501",
  "buildingPlaceId": "00000000-0000-0000-0000-000000000100",
  "floor": "5",
  "floorOrder": 5,
  "roomNumber": "501",
  "searchable": true,
  "status": "ACTIVE",
  "members": [
    {"nodeId": 635, "editorId": null, "role": "ROOM_DOOR", "primary": true},
    {"nodeId": 636, "editorId": null, "role": "ROOM_DOOR", "primary": false}
  ],
  "aliases": ["T동 501호"],
  "facility": null
}
```

숫자 ID와 UUID는 형식 예시다. 실제 환경의 진단·검수 결과를 사용한다. 지정한 장소의 `members`와 `aliases`를 전체 교체하며, 변경 목록에 없는 장소는 보존한다. 다른 장소의 문을 가져오려면 이전 장소도 같은 요청에서 명시적으로 변경해야 한다. 여러 장소의 병합·분할·재연결은 원자적으로 처리한다.

`facility`는 FACILITY에만 지정할 수 있다. 필드는 `category`, `onCampus`, `introduction`, `operatingHoursText`, `sourceRecordKey`, `sourceUrl`, `sourceVersion`이다. null이면 기존 콘텐츠를 보존하고, 객체를 보내면 각 콘텐츠 필드를 교체하므로 출처도 함께 보낸다. 기존 시설 원문의 충돌은 자동 선택하지 않는다.

- 활성 장소에는 대표가 필요하다. ROOM/FACILITY/POI는 `primary=true` 문이 호환 대표가 된다. BUILDING의 호환 대표는 `BUILDING_ANCHOR`이며 실제 입구를 primary로 별도 지정할 수 있다.
- ROOM의 문은 같은 건물·호실 번호여야 한다. V10부터 문마다 층이 달라도 명시적으로 같은 장소에 연결할 수 있으며, 요청의 `floor/floorOrder`는 대표 문과 일치해야 한다. 대표 문 변경 시 대표 층도 함께 갱신한다. `accessFloors`는 조회용 파생값이며 변경 요청으로 저장하지 않는다.
- 기존 건물 앵커 교체는 거부한다. 새 건물 노드 연결은 별도 검수 과제다.
- 대표 문 삭제는 같은 트랜잭션에서 대표를 재선택해야 한다.
- 마지막 문 삭제는 `ARCHIVED`, 빈 `members`로 명시적으로 보관한 뒤 수행한다. 콘텐츠와 과거 대표 이력은 남긴다.
- 구형 Facility PUT은 단일 문 시설의 카테고리 갱신을 지원한다. 다중 문 수정 및 장소에 매핑된 시설의 DELETE는 장소 변경 API를 요구하는 409다.

레이어 snapshot 저장에 `protocolVersion: 3`과 `placeChanges: { "places": [...] }`를 추가할 수 있다. 신규 Point는 `members[].editorId`로 참조하며 기존 노드는 `nodeId`로 참조한다. 둘 중 하나만 지정한다. 신규 장소는 temp 문자열 대신 클라이언트 UUID로 참조한다. 다른 레이어에 영향을 주면 `referenceRevisions`가 필요하다.

v3 snapshot에는 장소 목록 `places`와 Point의 `overlayable.placeId/placeRole/isPrimary`가 포함된다. v1/v2 요청에 이 필드가 없어도 기존 관계를 보존한다. 좌표·간선 편집은 허용하지만 매핑된 노드의 이름·검색 여부·건물·층·호실·타입 변경에는 명시적 v3 장소 변경이 필요하다.

v3 레이어 삭제도 `placeChanges`, `referenceRevisions`를 받을 수 있다. 복사는 새 장소·노드 ID를 만들며 복사 범위 안 문 그룹만 유지한다. 시설 소개·출처는 복제하지 않는다. ROOM 복사의 대상 건물이 아직 장소로 등록되지 않았다면 409이며 먼저 대상 건물을 검수·매핑한다.

## 오류와 운영 API

| HTTP | 코드 | 상황 |
| --- | --- | --- |
| 400 | `INVALID_PARAMETER` | 식별자 중복/누락, 잘못된 UUID·변경 목록 |
| 404 | `PLACE_NOT_FOUND` / `NODE_NOT_FOUND` | 대상 없음 |
| 404 | `ROUTE_NOT_FOUND` | 서로 다른 장소 사이에 가능한 경로가 없음 |
| 409 | `PLACE_INACTIVE` | 보관한 장소로 길찾기 |
| 409 | `PLACE_CONFLICT` | 장소 version·대표·역할·소속·원문 충돌 |
| 409 | `LAYER_CONFLICT` | 관련 레이어 revision 또는 소유권 변경 |

검수: `GET /api/admin/places/migration/diagnostics`, `POST /preview`, `POST /apply`는 [전환 문서](PLACE_MODEL_MIGRATION.md)를 따른다.

검색: `POST /api/admin/index/places/reindex`는 활성화 전에도 별도 장소 색인을 만들고 검증 후 `places-current` alias를 전환하며, `indexed`는 장소 문서 수다. 이전 장소 인덱스와 `nodes` 인덱스는 남긴다. `POST /api/admin/index/reindex`는 활성 모드에서 장소·노드 인덱스를 모두 재생성하되 `indexed`에는 장소 수만 반환한다. 비활성 모드에서는 노드 색인을 재생성하고 노드 수를 반환한다. 두 모드 모두 노드 색인의 변경·삭제 동기화를 유지하며, 장소 색인의 증분 동기화·실패 재시도는 활성 모드에서 수행한다. 장소 색인 실패는 DB 큐에 기록하고, 노드 색인 실패는 로그와 전체 재색인으로 복구한다.

그래프: 기존 `POST /api/admin/graph/reload`와 새 `GET /api/admin/graph/status`로 적재 상태를 확인한다. 실패 시 마지막 정상 스냅샷을 유지하고 재시도한다. 현재 서버 프로세스의 상태이며 다중 인스턴스 환경에서는 각 인스턴스 확인이 필요하다.
