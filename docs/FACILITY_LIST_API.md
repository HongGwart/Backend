# 편의시설 목록 API

#32의 전체·카테고리별 편의시설 조회 계약이다. 코드 구현 기준이며 배포 완료를 뜻하지 않는다. 프런트엔드의 기존 더미 목록 연결은 별도 작업이다.

## 요청

```http
GET /api/facilities
GET /api/facilities?category=CAFE
```

관리자 키가 필요 없는 조회 API다. `category`를 생략하면 전체 목록을 반환한다. 지정하면 앞뒤 공백을 제거하고 저장된 카테고리 문자열과 대소문자를 구분해 정확히 비교한다. 고정 enum으로 제한하지 않으므로 신규 코드도 저장된 값으로 조회할 수 있다.

| 입력 | 결과 |
| --- | --- |
| 파라미터 없음 | 조건에 맞는 전체 시설 |
| `category=CAFE` 또는 `category=%20CAFE%20` | `CAFE` 시설만 |
| 미등록 코드 | HTTP 200, `{"items":[]}` |
| 빈 문자열·공백만 있는 값·앞뒤 공백 제거 후 32자 초과 | HTTP 400, `INVALID_PARAMETER` |

`cafe`는 `CAFE`로 자동 변환하지 않는다. `page`, `size`, `limit` 등의 페이지네이션 계약은 없으며 조건에 맞는 모든 항목을 반환한다. 순서는 `displayName`, `placeId` 오름차순이다.

```sh
curl '<API_BASE_URL>/api/facilities'
curl --get '<API_BASE_URL>/api/facilities' --data-urlencode 'category=CAFE'
```

## 반환 대상

`place`의 `kind=FACILITY`, `status=ACTIVE`, `searchable=true`인 장소 중 `place_facility_profile`이 있고 유효한 대표 `FACILITY_ACCESS`가 연결된 장소를 반환한다. 교내·교외 시설 모두 포함한다.

한 장소에 문이 여러 개 있어도 `placeId`당 한 건이다. 구형 `facility` 행의 유무·개수·카테고리는 목록 포함 여부와 분류를 결정하지 않는다. 미매핑 구형 시설, 시설 프로필이 없는 장소, 비공개·보관 장소는 제외되므로 이 목록은 캠퍼스의 모든 편의시설을 검수했다는 뜻이 아니다.

`PLACE_MODEL_ENABLED`가 꺼져 있어도 목록은 같은 장소·시설 프로필을 조회한다. 이번 API 추가에 스키마 마이그레이션, DB 데이터 변경, 검색 재색인은 필요하지 않다.

## 응답

아래 식별자와 값은 형식 예시다. 실제 시설·배포 환경의 조회 결과가 아니다.

```json
{
  "items": [
    {
      "placeId": "00000000-0000-0000-0000-000000000101",
      "legacyNodeId": 1001,
      "displayName": "예시 카페",
      "category": "CAFE",
      "onCampus": true,
      "buildingPlaceId": "00000000-0000-0000-0000-000000000100",
      "buildingCode": "T",
      "buildingName": "예시 건물",
      "floor": "1",
      "floorOrder": 1,
      "roomNumber": "101",
      "lat": 37.55,
      "lng": 126.925,
      "entranceCount": 2,
      "introduction": null,
      "operatingHoursText": null
    }
  ]
}
```

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `items` | array | 조회된 시설. 없으면 `[]`. 별도 전체 개수 필드는 없으며 `items.length`로 확인 |
| `placeId` | UUID string | 목록 키·장소 상세·장소 길찾기에 사용할 논리적 시설 ID |
| `legacyNodeId` | int64 | 기존 노드 API에 사용할 대표 접근점 ID |
| `displayName` | string | 시설 표시명 |
| `category` | string | 시설 프로필에 저장된 카테고리 코드 |
| `onCampus` | boolean | 교내 여부 |
| `buildingPlaceId` | UUID string 또는 null | 소속 건물 장소 ID |
| `buildingCode` | string 또는 null | 건물 프로필의 코드. 프로필이 없으면 null |
| `buildingName` | string 또는 null | 건물 프로필 명칭, 없으면 건물 장소 표시명. 소속 건물이 없으면 null |
| `floor` / `floorOrder` | string / integer, 각각 null 가능 | 장소에 저장된 층 표시·정렬 값 |
| `roomNumber` | string 또는 null | 장소에 저장된 호실 번호 |
| `lat` / `lng` | number | 대표 접근점의 위도·경도 |
| `entranceCount` | int64 | 해당 장소에 연결된 `FACILITY_ACCESS` 수 |
| `introduction` | string 또는 null | 시설 자체 소개. 없으면 null이며 건물 소개로 대체하지 않음 |
| `operatingHoursText` | string 또는 null | 운영시간 원문. 없으면 null이며 실시간 영업 상태를 뜻하지 않음 |

오류는 공통 형식으로 반환한다.

```json
{
  "error": {
    "code": "INVALID_PARAMETER",
    "message": "category는 공백을 제외한 1~32자여야 합니다."
  }
}
```

## 화면·상세·길찾기 연동

시설 상세는 `GET /api/places/{placeId}`, 장소 길찾기는 `GET /api/route?...&toPlaceId={placeId}`로 연결한다. 장소 UUID 길찾기에는 기존과 같이 `PLACE_MODEL_ENABLED=true`가 필요하다. 대표 `legacyNodeId`와 `lat/lng`는 목록 표시·기존 API 호환용이며 길찾기가 반드시 그 문을 선택한다는 뜻이 아니다. 실제 도착 문은 경로 응답의 `usedNodeId`를 따른다.

이 목록 응답에는 사진 URL이 없다. `items[].placeId`를 [사진 조회 API](PLACE_PHOTO_API.md)에 전달해 정렬된 사진 목록을 받고 첫 번째 사진을 대표 이미지로 사용한다. URL 만료 처리는 [사진 프런트엔드 인계](PLACE_PHOTO_FRONTEND_HANDOFF.md)를 따른다.

현재 영업 여부(`openNow`), 사용자와의 거리, 거리순 정렬은 제공하지 않는다. 더미 값을 API 결과로 간주하거나 운영시간 문자열만으로 실시간 영업 여부를 확정하지 않는다. 프런트엔드는 배포 확인 후 `편의시설` OpenAPI 태그를 생성 대상에 포함하고 카테고리 버튼의 값을 저장된 코드와 연결해야 한다. 알 수 없는 카테고리와 nullable 필드도 처리한다.

관련 계약: [장소 모델 API](PLACE_MODEL_API.md), [프런트엔드 인계](PLACE_MODEL_FRONTEND_HANDOFF.md).
