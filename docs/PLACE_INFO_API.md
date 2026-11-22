# 장소 정보 API

건물·일반 호실·편의시설 카드에 표시할 소개를 조회하는 읽기 API다. 검색, 지도, 즐겨찾기에서 사용하는 기존 `nodeId`를 그대로 전달한다. 한줄소개 선택은 서버가 처리한다. 사진, 즐겨찾기 저장, 실시간 영업 여부는 이번 계약에 포함하지 않는다.

자료 적재 절차와 미확정 항목은 [장소 소개 데이터 적재](PLACE_CONTENT_IMPORT.md)를 참고한다. Swagger UI와 `/v3/api-docs`에도 아래 계약이 노출된다.

사진은 소개 응답에 넣지 않고 별도의 [장소 사진 조회 API](PLACE_PHOTO_API.md)로 제공한다. 장소 모델이 연결된 건물·노드 소개 응답의 `placeId`를 사용하며, 미매핑으로 `placeId`가 없으면 사진 ID를 추정하지 않는다. 화면별 연결은 [사진 프런트엔드 인계](PLACE_PHOTO_FRONTEND_HANDOFF.md)를 참고한다.

## 엔드포인트

| 메서드·경로 | 용도 | 성공 응답 |
| --- | --- | --- |
| `GET /api/buildings/{buildingCode}` | 건물 내부 지도에서 건물 상세 카드 조회 | `BuildingInfoResponse` |
| `GET /api/nodes/{nodeId}/place-info` | 선택한 건물·일반 호실·특별 호실 소개 조회 | `PlaceInfoResponse` |
| `GET /api/place-infos?nodeIds=101,102,103` | 겹친 마커·즐겨찾기 목록 일괄 조회 | `{ items, missingNodeIds }` |

건물 코드는 `T`, `MH`, `Z1`처럼 보낸다. 앞뒤 공백·영문 대소문자·끝의 `동`을 정규화하므로 `T`와 `t동`은 같은 코드다. 한글 건물 이름을 코드 대신 보내지 않는다.

노드 ID는 양의 64비트 정수다. 일괄 조회는 쉼표로 구분한 1~100개 ID를 받으며 100개 제한은 **중복 제거 전 입력 개수**에 적용한다. 빈 값, 빈 항목, 숫자가 아닌 값, 0, 음수, 64비트 범위 초과는 400이다. 중복 ID는 첫 등장 순서로 한 번만 처리한다.

## 건물 상세 응답

```json
{
  "nodeId": 101,
  "code": "T",
  "name": "제4공학관",
  "introduction": "컴퓨터공학과, 산업데이터 공학과 전용 강의실 및 열람실",
  "introductionStatus": "AVAILABLE",
  "mainEntranceText": "정문(3층), 후문(1층)",
  "operatingHoursText": "05:00 - 23:00",
  "facilityCounts": null
}
```

이 문서의 숫자 ID는 응답 형식 설명용 예시다. 실제 ID는 해당 환경의 조회 결과를 사용한다. T동의 이름·소개·출입구·시간 문자열은 Notion 원문이다.

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `nodeId` | integer | 기존 그래프의 건물 노드 ID |
| `code` | string | 정규화된 건물 코드 |
| `name` | string | 원본에서 확인한 건물 공식명 |
| `introduction` | string 또는 null | 건물 한줄소개 원문 |
| `introductionStatus` | `AVAILABLE` 또는 `MISSING` | 소개 문구 존재 여부 |
| `mainEntranceText` | string 또는 null | 주 출입구 원문. 라우팅용 출입구 노드 ID가 아님 |
| `operatingHoursText` | string 또는 null | 운영시간 원문. 영업 여부를 계산한 값이 아님 |
| `facilityCounts` | array 또는 null | 검증된 시설 목록에 한한 카테고리별 실제 시설 수 |

`facilityCounts`의 의미는 구별해야 한다.

- `null`: 시설 목록의 완전성이나 집계 가능 여부를 확인하지 못했다. 시설 수를 0으로 표시하지 않는다.
- `[]`: 목록이 완전하다고 확인되었으며 등록된 시설이 없다.
- `[{ "category": "...", "count": 2 }]`: 확인한 실제 시설 수. 같은 `sourceRecordKey`를 공유하는 복수 노드는 한 시설로 센다. 결과는 카테고리순으로 정렬된다.

현재 Notion 자료의 편의시설 칸은 모두 비어 있으므로 원본대로 적재한 건물의 `facilityCounts`는 `null`이다. 소개가 비어 있는 Z1·Z2·Z3·Z4는 `introduction: null`, `introductionStatus: "MISSING"`이다.

시설 추가·삭제, 시설의 노드·카테고리·교내 여부 변경, 노드 삭제·부모 변경이 있으면 기존 시설 목록 검수는 무효가 된다. DB는 소속 판정의 누락을 막기 위해 검수가 완료된 모든 건물의 완전성 표시를 해제하므로, 재검수·적재 전까지 해당 건물의 `facilityCounts`는 `null`이다. 부모 값이 그대로인 일반 스냅샷 저장은 이 표시를 유지한다.

## 선택한 장소 응답

일반 호실이 T동에 속한 경우의 예시다.

```json
{
  "nodeId": 102,
  "kind": "ROOM",
  "displayName": "T502",
  "building": { "nodeId": 101, "code": "T", "name": "제4공학관" },
  "floor": "5",
  "floorOrder": 5,
  "roomNumber": "502",
  "introduction": "컴퓨터공학과, 산업데이터 공학과 전용 강의실 및 열람실",
  "introductionSource": "BUILDING",
  "introductionSourceNodeId": 101,
  "introductionStatus": "AVAILABLE",
  "facility": null
}
```

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `nodeId` | integer | 선택한 노드 ID |
| `kind` | `BUILDING` / `ROOM` / `FACILITY` / `UNKNOWN` | 서버에서 확인한 장소 종류 |
| `displayName` | string 또는 null | 선택 노드의 표시명. 원래 그래프 이름을 유지함 |
| `building` | object 또는 null | 확인한 소속 건물 `{ nodeId, code, name }` |
| `floor` | string 또는 null | `B1`, `L`, `5` 등 원래 층 코드. 건물 자체는 null |
| `floorOrder` | integer 또는 null | 기존 노드의 층 정렬값. 건물 자체는 null |
| `roomNumber` | string 또는 null | 기존 호실 번호. 건물 자체는 null |
| `introduction` | string 또는 null | 해당 장소 카드에 표시할 소개 |
| `introductionSource` | `BUILDING` / `FACILITY` / null | 소개를 가져오는 콘텐츠 종류 |
| `introductionSourceNodeId` | integer 또는 null | 소개 출처의 **노드 ID**. facility 테이블 ID가 아님 |
| `introductionStatus` | `AVAILABLE` / `MISSING` / `UNRESOLVED` | 소개 존재 여부와 분류·소속 확인 상태 |
| `facility` | object 또는 null | 시설인 경우 `{ facilityId, category, onCampus, operatingHoursText }` |

`displayName`은 그래프의 이름이고 `building.name`은 원본의 공식 건물명이다. 카드에서 건물명·호실번호를 조합할 때에는 구조화된 `building`과 `roomNumber`를 사용한다. 문자열을 분해해 건물 소속을 다시 추정할 필요가 없다.

### 소개 선택 규칙

| 선택 대상 | `kind` | 소개 출처 | 소개가 없을 때 |
| --- | --- | --- | --- |
| 건물 프로필에 연결된 건물 노드 | `BUILDING` | 해당 건물 | `MISSING` |
| 시설 정보가 연결된 특별 호실·시설 노드 | `FACILITY` | 해당 시설 자체 | `MISSING`, 건물 소개로 대체하지 않음 |
| 시설 정보가 없고 호실 번호가 있는 일반 `POI` | `ROOM` | 확인한 부모 건물 | 건물 소개 공란이면 `MISSING`, 소속 불명이면 `UNRESOLVED` |
| 종류를 확인할 수 없는 노드 | `UNKNOWN` | 없음 | `UNRESOLVED` |

`AVAILABLE`은 소개 문구가 있는 상태다. `MISSING`은 소개의 출처를 정할 수 있지만 원본 문구가 없는 상태다. `UNRESOLVED`는 장소 종류나 일반 호실의 건물 소속을 확인할 수 없는 상태다. 세 상태 모두 존재하는 노드 조회에서는 200 응답이며, 프런트엔드는 문구가 없을 때 소개 영역을 생략하거나 자료 미등록 상태를 표시할 수 있다.

건물 소속은 `parent_node_id` 관계를 따라 확인한다. 단순한 `properties.building` 문자열이나 노드 이름으로 추측하지 않는다. 부모 관계 순환, 복수 건물 프로필, 잘못된 건물 타입, 최대 탐색 깊이를 넘긴 관계는 확인된 건물로 반환하지 않는다. 시설은 소속 건물을 확인하지 못하더라도 자체 소개가 확인되면 그 소개를 반환할 수 있으며 이때 `building`은 `null`이다.

`facility.operatingHoursText`는 시설 자체의 원문이고 건물 시간을 상속하지 않는다. 현재 자료만으로 `isOpen`, `closesAt` 같은 실시간 상태를 만들지 않는다. 일반 호실의 건물 출입구·운영시간이 필요한 화면은 `building.code`로 건물 상세 API를 조회한다.

## 일괄 조회와 부분 누락

`GET /api/place-infos?nodeIds=102,999,101,102`에서 999만 없다면 `items`에는 `nodeId` 102, 101의 완전한 `PlaceInfoResponse` 객체가 차례로 들어가고 `missingNodeIds`는 `[999]`다.

`items`에는 존재하는 ID만 최초 입력 순서대로 들어간다. `missingNodeIds`도 누락 ID의 최초 입력 순서를 유지한다. 모두 없는 ID라면 `items: []`와 해당 `missingNodeIds`를 200으로 반환한다. 소개가 없거나 소속이 불명인 **존재하는 노드**는 누락 목록이 아니라 `items` 안에서 상태를 표시한다.

## 오류

공통 오류 형식은 다음과 같다.

```json
{
  "error": {
    "code": "NODE_NOT_FOUND",
    "message": "노드를 찾을 수 없습니다"
  }
}
```

| HTTP | `error.code` | 조건 |
| --- | --- | --- |
| 400 | `INVALID_PARAMETER` | 잘못된 건물 코드, 노드 ID, 누락·빈 일괄 조회 입력, 100개 초과 |
| 404 | `BUILDING_NOT_FOUND` | 코드에 해당하는 건물 프로필이 등록되지 않음 |
| 404 | `NODE_NOT_FOUND` | 단건 조회 노드가 존재하지 않음 |
| 409 | `PLACE_INFO_CONFLICT` | 건물 상세 조회에서 건물 종류·시설 중복·소속 관계 순환 등의 충돌로 확인할 수 없음 |

기존 관리자 시설 저장 API도 소개의 소속을 보호한다. 이미 시설이 등록된 노드에 다른 시설을 중복 등록하거나, 건물 프로필이 연결된 노드에 시설을 등록하거나, 소개 프로필이 있는 시설의 `nodeId`를 다른 노드로 바꾸면 `409 PLACE_INFO_CONFLICT`다. 정상적인 시설 카테고리·`properties` 수정은 독립된 소개 프로필을 보존한다.

## 화면 연결

| Figma 화면 | 사용할 조회 |
| --- | --- |
| 홈_겹쳐진 마커 클릭 시 | 후보들의 `nodeId`로 일괄 조회 후 카드별 `introduction` 표시 |
| 홈_겹쳐진 즐겨찾기 클릭 시 | 저장된 `nodeId`로 일괄 조회. 건물·일반 호실·시설 혼합 가능 |
| 건물 내부 지도 | 건물 코드로 건물 상세 조회 |
| 건물 내부 지도_강의실 선택 시 | 선택한 노드로 단건 장소 조회. 필요한 건물 정보는 응답의 `building.code`로 조회 |
| 특별 호실·편의시설 상세 | 동일한 단건 장소 조회. `FACILITY`의 자체 소개와 시설 운영시간 사용 |

기존 노드 상세·검색·경로 API를 이 응답으로 교체하지 않는다. 지도 좌표나 길찾기는 기존 계약을 사용하고, 이 API는 화면에 필요한 장소 소개를 추가 제공한다. 새 JSON 응답에 사진 필드는 없다.
