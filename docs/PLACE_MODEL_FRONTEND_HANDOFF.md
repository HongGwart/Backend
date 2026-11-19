# 장소 모델 프론트엔드 연동 계약

이 문서는 장소 검색·다중 출입구 길찾기·소개 API를 사용하는 프론트엔드의 적용 계약이다. `PLACE_MODEL_ENABLED=true`와 미매핑 노드 검색 호환 개선을 포함한 서버를 대상으로 한다. 배포·재색인·기능 활성화의 성공 여부를 보고하는 문서는 아니며, 실제 적용 상태는 운영 검증 결과로 별도 확인한다. 이 문서를 작성하면서 프론트엔드 코드는 수정하지 않았다.

상세 계약은 [장소 모델 API](PLACE_MODEL_API.md), [소개 API](PLACE_INFO_API.md), 운영 절차는 [전환 문서](PLACE_MODEL_MIGRATION.md)를 함께 참고한다. #13의 실내 비율·엘리베이터 혼잡 표시는 [라우팅 지표 API](ROUTE_INDICATORS_API.md)에 별도로 정리한다. 새 필드는 구현·검증 후 배포할 대상이며 실제 배포 확인 후 연동한다.

#32의 [편의시설 목록 API](FACILITY_LIST_API.md)는 `GET /api/facilities`로 전체, `?category=CAFE`로 카테고리별 목록을 제공하며 `PLACE_MODEL_ENABLED`와 관계없이 조회한다. 배포 확인 후 `편의시설` OpenAPI 태그를 생성 대상에 추가하고 기존 편의시설 더미 목록을 연결해야 한다. `items[].placeId`를 키로 사용하고, nullable 정보·미등록 카테고리의 빈 목록을 처리한다. 사진·실시간 영업 여부·거리 정보는 제공하지 않는다.

#39의 사진은 목록·소개 응답과 분리한 [장소 사진 조회 API](PLACE_PHOTO_API.md)로 제공한다. 기존 `placeId`에 등록한 R2 파일의 URL과 만료 시각을 반환한다. 건물·시설 상세, 대표 썸네일, 즐겨찾기의 ID 연결과 URL 갱신은 [사진 프런트엔드 인계](PLACE_PHOTO_FRONTEND_HANDOFF.md)를 따른다.

## 현재 코드에서 필요한 변경

아래 경로는 HongGwart 작업 공간 기준이다.

| 우선순위 | 현재 코드 | 필요한 연동 |
| --- | --- | --- |
| 필수 | `Frontend/src/api/route/useRouteSearch.ts` | `routes.length === 0`을 실패로 처리하기 전에 `status === "SAME_PLACE"`를 성공으로 분기한다. |
| 필수 | `Frontend/src/screens/NavigationScreen.tsx`, `RouteGuidanceScreen.tsx` | 동일 장소 안내를 별도 표시하고 경로 선택·지도선·길 안내 시작을 만들지 않는다. |
| 필수 | `Frontend/orval.config.ts`, `src/api/generated/**` | API 태그 필터를 확장하고 최신 OpenAPI로 요청 함수·DTO·Zod를 함께 재생성한다. |
| 필수 | `Frontend/src/api/search/useSearchSuggestions.ts` | `placeId`, `placeKind`, `entranceCount`를 보존하고 `placeId=null`인 서버 결과도 숫자 `nodeId`로 계속 사용할 수 있게 한다. |
| 필수 | `Frontend/src/api/route/useRouteSearch.ts` | 활성화 전 경로 캐시를 재사용하지 않도록 갱신한다. 현재 `staleTime: Infinity`다. |
| #13 배포 후 지표 표시 적용 시 | 길찾기 DTO·경로 카드·엘리베이터 안내 | 후보별 `indoorPercent`, `elevatorCongested`와 ELEVATOR의 `meta.congested`를 읽는다. STAIR에서는 키가 생략된다. 시각 의존 응답이므로 이전 혼잡 값을 무기한 재사용하지 않는다. |
| UUID 기반 화면 적용 시 | `Frontend/src/types/room.ts`, 검색 결과·네비게이션·즐겨찾기 타입 | UUID 문자열과 기존 숫자 노드 ID를 분리한다. 현재 `RoomShape.placeId`는 `number \| null`이라 서버 UUID를 담을 수 없다. |
| 상세·소개 적용 시 | `Frontend/src/api/node/useNodeDetail.ts`, 건물·실내·마커 카드 | 장소 상세의 `primary`와 기존 노드 상세의 `isPrimary`를 구분하고, 소개를 서버 응답으로 표시한다. |
| 장소 단위 저장 적용 시 | `Frontend/src/hooks/useFavorites.tsx` | 건물명/호실명 기반 키를 서버 장소 식별자와 분리한다. 동일 이름의 다른 장소를 합치지 않는다. |

## 1. OpenAPI 재생성과 타입 범위

현재 Orval 설정은 `검색`, `길찾기`, `평면도 기준 꼭짓점` 태그만 포함한다. 새 API를 생성하려면 `장소`, `장소 소개`도 포함해야 한다. `/api/admin/**`를 제외하는 기존 필터는 유지한다.

대상 스키마는 `https://dev-api.honggwart.com/v3/api-docs`다. 설정을 갱신한 뒤 `Frontend`에서 `npm run api:gen`을 실행한다. 생성 파일을 직접 수정하는 방식으로 맞추지 않는다.

현재 생성물에서 누락되거나 오래된 계약은 다음과 같다.

- `RouteResponse`: 현재 `routes`만 선언한다. `status`, 최상위 `summary`를 읽어야 한다.
- #13 배포 후 `SummaryDto`의 `indoorPercent`(0~100 정수), `elevatorCongested`(boolean), `FloorChangeMetaDto`의 ELEVATOR 전용 `congested`를 반영한다. SAME_PLACE 최상위 summary에는 새 필드가 없다. 혼잡은 시간표 규칙이며 실시간 측정으로 표현하지 않는다.
- `RouteParams`: 현재 두 숫자 노드 ID가 필수다. 각 끝점에 숫자 노드 ID 또는 UUID 장소 ID 중 하나를 보낼 수 있어야 한다.
- `EndpointDto`: `placeId`가 없고 `nodeId`, `lat`, `lng`의 `null`을 표현하지 못한다. 일반 POI의 `usedNodeId`가 요청 ID와 항상 같다는 기존 주석도 더 이상 맞지 않는다.
- `NodeSuggestionResponse`: `placeId`, `placeKind`, `entranceCount`가 빠져 있다.
- `NodeDetailResponse`, `EntranceSummary`: 장소 UUID, 역할·좌표·층 등 확장 필드를 반영해야 한다.
- 장소 상세·배치, 건물 소개·노드 소개·소개 배치의 요청 함수와 DTO를 추가한다.
- `honggwart.zod.ts`도 재생성한다. `optional()`은 필드 생략을 허용할 뿐 `null`을 허용하지 않으므로 nullable 계약을 별도로 확인한다.

생성 후 TypeScript 검사와 실제 응답 파싱으로 확인한다. 숫자 ID를 UUID로 변환하거나 nullable 값을 임의의 `0`, 빈 문자열, `(0,0)`으로 바꾸지 않는다.

## 2. 장소 ID와 노드 ID

| 값 | 타입·의미 | 사용처 |
| --- | --- | --- |
| `placeId` | UUID 문자열. 논리적 장소 하나 | 장소 상세, 장소 기준 선택·즐겨찾기, 장소 길찾기 |
| `nodeId` | 숫자. 실제 지도 노드 하나 | 기존 상세·소개, 지도 접근점, 미매핑 노드 길찾기 |
| `legacyNodeId` | 숫자 또는 null. 장소의 호환용 대표 노드 | 기존 노드 API와의 연결 |
| `usedNodeId` | 숫자. 해당 경로 모드가 선택한 실제 접근 노드 | 출발·도착 문 표시 및 경로 안내 |

검색 결과나 화면 선택 상태에는 두 식별자를 함께 보존할 수 있다.

```ts
type SelectedDestination = {
  placeId: string | null;
  nodeId: number;
  displayName: string;
  placeKind: 'BUILDING' | 'ROOM' | 'FACILITY' | 'POI' | null;
};

const destinationKey = (item: SelectedDestination) =>
  item.placeId ? `place:${item.placeId}` : `node:${item.nodeId}`;
```

`RoomShape.id` 같은 SVG 도형 ID, 앱 더미 ID, 숫자 `nodeId`를 UUID용 `placeId`로 재사용하지 않는다. 도형에 서버 장소를 연결할 때는 `placeId: string | null`과 필요한 `nodeId`를 별도로 둔다.

같은 건물·층·호실 번호 또는 표시명이 같아도 `placeId`가 다르면 서로 다른 장소다. 도면에서 분리된 동명 호실이 존재한다. 클라이언트에서 이름이나 `building/room` 조합만으로 서버 결과를 다시 합치지 않는다.

#30/V10부터 검수한 복층 호실은 여러 층의 문이 같은 `placeId`를 공유할 수 있다. 장소 상세·배치의 `accessFloors: {floor: string, floorOrder: number}[]` 또는 `entrances`로 도면 층을 대조한다. ROOM의 최상위 `floor/floorOrder`는 대표 문의 층이므로 이 값만으로 다른 층의 후보를 제외하지 않는다. 노드 소개 응답은 요청한 문 자체의 층을 유지한다. 변경은 백엔드 계약이며 프런트엔드 적용은 별도다. [복층 호실 계약](MULTIFLOOR_ROOMS.md)을 참고한다.

기존 숫자 노드 기반 선택·즐겨찾기는 계속 사용할 수 있다. UUID 사용으로 전환할 경우 `RouteLocationSelection`, `RouteGuidance` 파라미터, `useRouteButtonProps`, 검색 선택, 출발/도착 바꾸기 동작까지 같은 식별자 모델을 전달해야 한다. 한 화면만 UUID를 저장하고 다음 화면에서 숫자 ID로 캐스팅하면 안 된다.

## 3. 검색: 장소 결과와 미매핑 결과를 함께 처리

`GET /api/search/autocomplete?q=T501&limit=10`의 배열은 `suggestions`다.

```json
{
  "suggestions": [{
    "nodeId": 635,
    "displayName": "T동 501호",
    "nodeType": "POI",
    "category": null,
    "placeId": "1c0f787e-3380-4240-8474-f3ca97700f75",
    "placeKind": "ROOM",
    "entranceCount": 2
  }]
}
```

이 예시는 develop DB의 저장된 T501 매핑에 근거한 식별자 예시다. 검색 순위·배포 완료 여부를 나타내는 실행 결과는 아니다.

미매핑 검색 호환 개선을 적용한 서버에서는 활성화 후에도 검수가 끝나지 않은 검색 가능한 노드가 검색될 수 있다. 이 결과는 `nodeId`를 유지하며 `placeId`, `placeKind`, `entranceCount`가 `null`이다.

- `placeId=null`을 더미 항목이나 검색 실패로 취급하지 않는다. `/api/nodes/{nodeId}` 및 숫자 ID 길찾기로 연결한다.
- `entranceCount=null`은 미확정이며 0개라는 뜻이 아니다.
- 매핑된 여러 문은 서버가 장소 한 건으로 반환한다. 같은 장소의 문별 결과를 프론트에서 다시 생성하지 않는다.
- 목록·즐겨찾기 키는 UUID가 있으면 UUID, 없으면 숫자 노드 ID로 구분한다.
- `placeKind`는 논리적 종류이고 `nodeType`은 대표 노드의 물리 타입이다. `POI`라는 노드 타입만으로 일반 강의실이라고 분류하지 않는다.

현재 `toSearchResultItem()`은 이름 정규식과 `nodeType`으로 건물/강의실을 판단하고 `category` 및 새 장소 필드를 버린다. 장소·시설 카테고리를 보존하는 어댑터가 필요하다. 이름이 `R410 (중앙)`처럼 구분명을 포함할 수 있으므로 문자열을 분해해 소속을 확정하지 않는다. 상세 화면에서는 API의 `building`, `floor`, `roomNumber`를 사용한다.

현재 `MERGE_LOCAL_DUMMY=true`이며 더미 중복 제거 키는 `building/room`이다. 이 규칙을 서버 장소 동일성 판정으로 확대하지 않는다. 실제 서비스 결과가 없는 더미를 선택했을 때와 `placeId=null`인 실제 서버 노드를 선택했을 때를 구별한다.

## 4. 길찾기 요청과 동일 장소 성공

각 끝점에는 식별자를 정확히 하나만 보낸다. UUID를 선택했다면 같은 끝점의 숫자 ID는 요청 파라미터에서 생략한다.

```http
GET /api/route?fromNodeId=635&toNodeId=636
GET /api/route?fromPlaceId=1c0f787e-3380-4240-8474-f3ca97700f75&toNodeId=636
GET /api/route?fromPlaceId=1c0f787e-3380-4240-8474-f3ca97700f75&toPlaceId=1c0f787e-3380-4240-8474-f3ca97700f75
```

T501의 635·636은 같은 장소의 접근 노드이므로 활성화된 계약에서 위 요청은 HTTP 200과 다음 응답을 반환한다.

```json
{
  "status": "SAME_PLACE",
  "summary": { "distanceMeters": 0, "durationSeconds": 0 },
  "routes": []
}
```

현재 `useRouteSearch.ts`의 `!!data && routes.length === 0` 조건은 이를 `notFound=true`로 만든다. 응답 상태를 먼저 분기하고 `NavigationScreen`과 `RouteGuidanceScreen`까지 별도 성공 상태를 전달해야 한다.

```ts
const samePlace = data?.status === 'SAME_PLACE';
const routeNotFound =
  apiError?.status === 404 && apiError.code === 'ROUTE_NOT_FOUND';

const routes = data?.status === 'ROUTES_FOUND'
  ? data.routes.map(toRouteView).filter(view => view !== null)
  : [];
```

위 코드는 분기 방향을 설명하는 예시다. 생성 DTO의 실제 필수/선택 필드에 맞춰 완성한다.

동일 장소일 때는 “출발지와 도착지가 같은 장소예요” 같은 성공 안내와 0m·0초를 표시할 수 있다. 경로선, 경로 영역, 단계, 임의 출입구, 길 안내 시작 버튼은 만들지 않는다. `toRouteView()`에 빈 경로를 강제로 넣거나 더미 경로로 대체하지 않는다. 현재 `minutes()`가 최소 1분으로 반올림하므로 동일 장소 요약에는 이 변환을 적용하지 않는다.

다른 장소의 성공은 `status="ROUTES_FOUND"`, 최상위 `summary=null`, 실제 후보가 들어 있는 `routes[]`다. 거리·시간은 각 후보의 `summary`를 사용한다. 보행 거리가 0인 엘리베이터 이동도 있을 수 있으므로 `distanceMeters === 0`으로 동일 장소를 판정하지 않는다.

오류는 코드로 구별한다.

| 응답 | 화면 처리 |
| --- | --- |
| 200 `SAME_PLACE` | 동일 장소 성공 |
| 200 `ROUTES_FOUND` | 반환된 모드의 경로 목록 |
| 404 `ROUTE_NOT_FOUND` | 서로 다른 장소 사이 가능한 경로 없음 |
| 404 `NODE_NOT_FOUND` / `PLACE_NOT_FOUND` | 선택 대상 삭제·변경 가능. 상세를 갱신하고 다시 선택하도록 안내 |
| 409 `PLACE_INACTIVE` | 보관된 장소. 새 길찾기 대상으로 사용하지 않음 |
| 400 `INVALID_PARAMETER` | 식별자 중복/누락 또는 형식 오류 |

현재처럼 모든 404를 “두 장소를 잇는 경로 없음”으로 묶지 않는다.

## 5. 실제로 선택한 문과 표시 좌표

각 `routes[].from`·`to`는 다음을 구별한다.

- `nodeId`: 요청한 숫자 ID. UUID만 요청한 끝점은 `null`.
- `placeId`: 해석한 UUID. 미매핑 노드는 `null`.
- `usedNodeId`: 실제 선택한 접근 노드. 매핑된 일반 POI도 요청 노드와 다를 수 있다.
- `entranceName`: 선택한 접근점 이름. `ENTRANCE` 타입뿐 아니라 `ROOM_DOOR`에 해당하는 POI에서도 제공될 수 있다.
- `multiEntrance`: 명시적 접근점이 2개 이상인지 여부.
- `lat`, `lng`: 표시 좌표. 확인된 표시 좌표가 없으면 `null`.

예를 들어 출발로 635를 요청해도 모드별 최적 경로는 같은 T501의 636을 사용할 수 있다. 출입구 표시와 안내는 `usedNodeId`와 반환된 경로선을 따른다. `primary` 문이나 요청 `nodeId`를 고정해 경로를 다시 구성하지 않는다.

`nodeId=null`이더라도 정상적인 UUID 기반 경로다. `lat/lng=null`을 `(0,0)`으로 대체하지 않는다. 경로 지도는 실제 `polyline`과 후보 `summary.bound`를 사용하고, 장소 표시 좌표가 없는 카드·마커는 별도로 처리한다.

## 6. 상세와 소개

| 화면에 이미 있는 식별자 | 조회 |
| --- | --- |
| UUID 장소 ID | `GET /api/places/{placeId}` |
| 숫자 노드 ID | `GET /api/nodes/{nodeId}`와 `GET /api/nodes/{nodeId}/place-info` |
| 건물 코드 | `GET /api/buildings/{buildingCode}` |
| 겹친 마커·즐겨찾기 숫자 노드 목록 | `GET /api/place-infos?nodeIds=635,636` |
| UUID 장소 목록 | `GET /api/places?placeIds={uuid1},{uuid2}` |

배치 입력은 최대 100개다. UUID 배치는 UUID 중복을 제거하고 `missingPlaceIds`를 반환한다. 노드 소개 배치는 입력 숫자 ID 중복만 제거한다. 635·636이 같은 장소여도 두 입력 노드의 소개 응답은 각각 유지한다. 배열 길이나 인덱스만으로 카드와 결합하지 말고 반환 식별자로 연결하며 `missingNodeIds`/`missingPlaceIds`를 처리한다.

출입구 필드에는 호환 차이가 있다.

| API | 대표 접근점 필드 | 목록의 의미 |
| --- | --- | --- |
| `/api/places/{placeId}` | `entrances[].primary` | 실제 접근점. `nodeId`, `role`, 좌표·층, `nodeType`, `layerId` 포함 |
| `/api/nodes/{nodeId}` | `entrances[].isPrimary` | 활성화 시 같은 장소의 명시적 접근점. 역할·좌표·층 포함 |

현재 `formatEntrances()`는 `isPrimary`를 읽는다. 장소 상세를 그대로 전달하면 `primary`를 놓치므로 응답 종류별 어댑터를 둔다. `primary`는 최단경로에서 반드시 쓰는 문이 아니며, 건물 앵커는 출입구 목록에서 제외된다. 실제 문 목록에 `primary=true`가 없을 수도 있다.

소개는 서버의 `placeInfo` 또는 노드 소개 응답을 그대로 사용한다.

| 종류 | 소개 의미 |
| --- | --- |
| `BUILDING` | 건물 자체 소개 |
| `ROOM` | 확인된 소속 건물 소개. `introductionSource="BUILDING"` |
| `FACILITY` | 시설 자체 소개. 없으면 `null`이며 건물 소개로 대체하지 않음 |
| 장소 모델의 `POI` | 소개 API에서는 `kind="UNKNOWN"`일 수 있음. 확인되지 않은 소개·용도를 만들지 않음 |

`introductionStatus="MISSING"`은 원문이 비어 있는 상태이고 `UNRESOLVED`는 분류·소속 등을 확인하지 못한 상태다. 둘 다 존재하는 대상의 200 응답일 수 있다. `introduction=null`일 때 더미 문구나 건물 소개를 자동 대입하지 않는다. 시설 소개가 없다고 일반 강의실로 재분류하지 않는다.

`facilityId`는 기존 시설 행이 없으면 `null`일 수 있다. `facilityCounts=null`은 집계 미확정이고 `[]`는 확인된 0개다. 운영시간은 원문 문자열이며 실시간 영업 여부가 아니다. 사진은 이번 API 범위에 포함되지 않는다.

현재 `MapScreen`, `BuildingDetailScreen`, `BuildingIndoorScreen`은 더미 마커 또는 네비게이션의 `description`을 카드에 전달한다. 선택한 노드/장소 ID로 소개를 조회하는 흐름으로 연결해야 한다. 정적 `description`을 선택한 모든 호실·시설에 공통 적용하지 않는다.

## 7. 캐시와 저장된 선택값

현재 경로 훅과 건물 노드 조회는 `staleTime: Infinity`이며, QueryClient 기본값은 60초다. 앱이 다시 활성화되어도 Infinity로 지정된 기존 경로가 자동으로 새 장소 계약으로 바뀌지는 않는다.

- 기능 전환을 적용하는 앱 릴리스 또는 새 길찾기 세션 시작 시 기존 경로 캐시를 무효화한다. 동일한 635→636 요청의 이전 경로가 새 `SAME_PLACE` 결과를 가리지 않게 한다.
- 검색, 노드/장소 상세, 소개, 건물 코드 조회 캐시도 전환 시 갱신한다.
- 생성된 현재 키는 경로 `['/api/route', params]`, 검색 `['/api/search/autocomplete', params]`, 노드 상세 `['/api/nodes/635']` 형태다. `['/api/nodes']`만으로 문자열 경로 하위 키 전체가 일치한다고 가정하지 않는다. 생성 key helper 또는 경로를 검사하는 predicate를 사용한다.
- UUID 요청을 추가할 때 출발·도착 식별자와 모드를 실제 요청 형태 그대로 캐시 키에 포함한다. 서로 같은 장소를 뜻하더라도 요청 `nodeId`가 다른 응답을 무조건 하나의 캐시로 합치지 않는다.
- 안내 도중 선택한 경로를 고정하는 기존 동작은 유지할 수 있다. 전환/재탐색을 안내 세션 밖에서 수행하고, 저장된 `api-{mode}` 경로 ID만으로 새 응답과 과거 안내 단계를 섞지 않는다.
- 즐겨찾기 저장소는 캐시 무효화로 삭제하지 않는다. 기존 `nodeId`가 있으면 상세의 `placeId`로 점진 연결하고, 이름만 있는 항목은 추측해 UUID를 배정하지 않는다.

## 8. 인계 후 확인할 시나리오

1. T501 검색은 매핑된 장소 한 건이며 두 접근점 정보를 유지한다. 상세 UUID는 `1c0f787e-3380-4240-8474-f3ca97700f75`, 대표 숫자 ID는 635, 접근점은 635·636이다. 이 값은 환경별 하드코딩 대신 API 결과로 저장한다.
2. 635→636, 같은 UUID→같은 UUID, UUID→636 모두 `SAME_PLACE` 성공 화면을 표시한다. “경로 없음”, 1분, 더미 경로를 표시하지 않는다.
3. 다른 장소로 이동할 때 `usedNodeId`가 선택한 숫자 ID와 달라도 올바른 문과 경로를 안내한다. UUID 요청의 nullable `nodeId`도 파싱한다.
4. `placeId=null`인 미매핑 서버 검색 결과를 선택해 기존 상세·숫자 길찾기를 사용할 수 있다.
5. 이름·호수는 같지만 UUID가 다른 분리실을 목록과 즐겨찾기에 각각 유지한다.
6. 건물·일반 호실은 건물 소개를, 시설은 시설 소개만 표시한다. 빈 시설 소개·미확정 집계를 임의 문구나 0개로 대체하지 않는다.
7. 기존 경로·검색 캐시가 있는 앱에서 전환을 적용해도 새 계약을 반영한다. 진행 중 안내 화면은 선택한 경로와 단계가 뒤섞이지 않는다.
8. `ARCHIVED`, 삭제된 대상, 실제 경로 없음은 서로 다른 응답 코드에 맞게 처리한다.
