# SPEC_ALIGNMENT.md — 기획·디자인 소스 대조 결과 (참조 전용)

## §0. Context

`.claude/` 설계 문서가 두 개의 원본 소스를 빠짐없이 반영하고 있는지 대조한 결과를 기록한다.

| 항목 | 내용 |
|------|------|
| 검증 일자 | 2026-07-30 |
| Source 1 (기획) | Notion — [홍그와트에서 필요한 기능](https://app.notion.com/p/3ad449db63b280e6bfa8d5f1f9ca67bc) |
| Source 2 (디자인) | Figma — [홍그와트](https://www.figma.com/design/wBmdGsOm57yQ6K7dRYhfxT/홍그와트?node-id=0-1) (fileKey `wBmdGsOm57yQ6K7dRYhfxT`, 페이지 `0:1`의 최상위 프레임 40개. 이 외 최상위 노드 11개는 캔버스 구획 라벨 `DHS / Header / Group`으로 화면이 아님) |
| 대조 대상 | `.claude/` 7개 문서 + [../DRAFT.md](../DRAFT.md) |

**이 문서의 성격**

- **확정 설계가 아니다.** 각 영역의 확정 설계는 [DATA_MODEL.md](DATA_MODEL.md) / [ROUTING.md](ROUTING.md) / [SEARCH.md](SEARCH.md) / [API.md](API.md)에 있고, 이 문서는 그것들을 **바꾸지 않는다**.
- #13의 실내 비율·혼잡 표시는 아래 설계 결정에 따라 구현·검증 후 배포할 대상이다. `해결` 표시는 계약 결정의 완료이며 서비스 배포·검증 성공을 뜻하지 않는다. 상세 전달 계약은 [ROUTE_INDICATORS_API.md](../docs/ROUTE_INDICATORS_API.md)를 따른다.
- 목적은 **추적**이다. "어떤 화면이 백엔드 지원을 못 받는가", "어떤 소스 간 충돌이 미결인가"에 이 문서 하나로 답할 수 있어야 한다.
- §4·§5의 항목 중 `미결` 표기된 것만 열려 있다. 결정된 항목은 해당 영역 문서에 이미 반영되어 있으며 여기에는 결정 내용과 반영 위치를 남긴다.

**전제**: 이 저장소는 **백엔드 API 설계만** 다룬다. [../DRAFT.md](../DRAFT.md) §1.1은 프론트엔드 구현·지도 타일 렌더링·좌표계 변환·클라이언트 UI를 명시적 범위 밖으로 선언한다. 따라서 `.claude/`에 **화면 목록이 없는 것 자체는 설계 의도**이며 결함이 아니다. 이 문서가 문제 삼는 것은 *화면의 존재*가 아니라 *화면이 요구하는 백엔드 데이터·엔드포인트의 부재*다.

또한 **프론트 전담으로 확정된 기능(§4-1~3)의 `❌`는 백엔드 결함이 아니다.** 해당 화면은 백엔드 지원 없이 프론트가 로컬 상태로 처리하는 것이 설계다.

### 결정 이력

| 일자 | 결정 | 반영 |
|------|------|------|
| 2026-07-30 (1차) | Figma발 gap은 **기록만**, 충돌은 **표기만**, 드리프트는 **보고서에만** | 본 문서 신설 |
| 2026-07-30 (2차) | **즐겨찾기·기본 출발지·최근 검색은 프론트 전담** → 백엔드 사용자 인증 **비대상 확정** (`/api/admin/**` 보호는 별개로 존치) | §4-1·2·3 해결. [ARCHITECTURE.md](ARCHITECTURE.md) 기술 스택 표, [API.md](API.md) 목표절, [PLAN.md](PLAN.md) 보류 항목 |
| 2026-07-30 (2차) | **`/api/route`는 경로 후보 3개를 한 번에 반환**하고 각 후보에 `mode` 포함 | §5-1 해결. [API.md](API.md) §2 `routes[]`, [ROUTING.md](ROUTING.md) §6 |
| 2026-07-30 (2차) | `실내 40%` 지표는 이번 범위 밖 | §4-9 미결 유지 |
| 2026-07-30 (3차) | **실내 회전 지시는 고려하지 않음** — 실외 회전만 생성하는 기존 정책 확정 | §5-2 해결. 문서 변경 없음(기존 서술 유지) |
| 2026-07-30 (3차) | **현재 위치 출발은 존재하지 않음** — 출발·도착 모두 노드 id로만 지정 | §5-3 해결. 문서 변경 없음(기존 계약 유지) |
| 2026-07-30 (4차) | **실내/실외는 간선이 판단하고 노드에는 indoor가 없음** — `edge.is_indoor` 추가, `node.is_indoor` 제거 | §1-8·§4-14 해결. [DATA_MODEL.md](DATA_MODEL.md) §2 스키마, [ROUTING.md](ROUTING.md) §4 `edgePath`·§5 판정 규칙, [API.md](API.md) §2 `polyline[].indoor`·`features` |
| 2026-07-30 (5차) | **Place 3테이블 폐기, Node 중심 모델로 전환** — `Node`가 검색·라우팅 단일 단위, 포함 관계는 `parent_node_id` 자기참조, 편의시설·교외 상점은 `facility`가 `node_id` FK로 참조하는 속성 전용 테이블 | §1-3·5·6 근거 교체, §4-7 부분 해결, §5-6 부분 해결. [DATA_MODEL.md](DATA_MODEL.md) 전면, [SEARCH.md](SEARCH.md)·[API.md](API.md)·[ROUTING.md](ROUTING.md)·[ARCHITECTURE.md](ARCHITECTURE.md)·`V1__init.sql` |
| 2026-10-01 | **`실내 n%`는 거리 기준 비율을 반올림한 정수**(`summary.indoorPercent`) | §4-9 해결. [API.md](API.md) §2 `summary` |
| 2026-10-01 | **엘리베이터 혼잡은 정적 시간표 규칙** — 평일 9~18시 각 정각 10분 전부터 정각 직전까지, 엘리베이터 도착 예상 시각 기준. 경로 탐색에는 미반영 | §4-10 해결. [API.md](API.md) §2 `summary.elevatorCongested`·`meta.congested`·"엘리베이터 혼잡 판정" |
| 2026-10-20 | #13 현행 정책 통합: 실내 비율은 엘리베이터를 제외한 보행 거리 기준(계단 포함). 혼잡 ETA는 앞선 보행·계단·엘리베이터 전체 예상 시간 누적. ELEVATOR만 `meta.congested` 제공, STAIR 생략, SAME_PLACE 유지 | [라우팅 지표 API](../docs/ROUTE_INDICATORS_API.md). 구현·검증 후 배포 대상 |

---

## §1. Notion ↔ `.claude` 대조

Notion 기획서의 모든 문장이 `.claude` 문서에 반영되어 있다. 미확정 2건은 §4로 이관.

| # | Notion 명세 | 반영 위치 | 상태 |
|---|------------|-----------|------|
| 1 | 지도가 핵심 — 노드와 간선이 데이터 모델로서 필요 | [DATA_MODEL.md](DATA_MODEL.md) §2 `node` / `edge` | ✅ |
| 2 | 각 노드는 geocode(위경도)를 가진다 | `node.lat` / `node.lng DOUBLE PRECISION NOT NULL` | ✅ |
| 3 | 검색 불가 노드 — 의미 있는 장소가 아니라 곡선 경로 표시용 | `node.searchable` 플래그 ([DATA_MODEL.md](DATA_MODEL.md) §1). `searchable = true`인 노드만 색인되므로 곡선용 `WAYPOINT`·`JUNCTION`은 검색되지 않는다 ([SEARCH.md](SEARCH.md) §2). Notion 문장을 그대로 옮긴 플래그다. [API.md](API.md) `polyline`은 "곡선이면 모든 점이 포함됨" | ✅ |
| 4 | 노드 위경도가 겹칠 수 있음 (건물 층이 달라서) | `node.floor INTEGER NOT NULL DEFAULT 0` + `idx_node_floor(floor)`. 층 구분이 좌표가 아닌 `floor`로 이루어짐 | ✅ |
| 5 | 상징적 노드 — 여러 노드를 포함. 'T동'만 검색해도 옵션(최단/비 회피/계단 회피)에 따라 T동 소속 임의 노드에 도착해야 함 | `node.parent_node_id` 자기참조 포함 관계 + [ROUTING.md](ROUTING.md) §4 **가상 노드 기반 다중 출발/다중 도착 Dijkstra**. 상징 노드(`node_type = SYMBOLIC`)를 검색하면 자손 중 `ENTRANCE` 노드 집합이 도착 후보가 된다. 가상 종점 `t*`에 모든 후보 노드를 weight 0으로 연결해 한 번의 탐색으로 최적 입구를 자동 선택하고, `usedTarget`으로 실제 도착 노드를 반환 | ✅ **요구를 정확히 구현** |
| 6 | 편의시설은 노드로 FK를 가질 수 있다 | `facility.node_id → node(id) NOT NULL` ([DATA_MODEL.md](DATA_MODEL.md) §2). Notion 명세대로 방향이 시설 → 노드이며, `facility`는 카테고리·부가 속성만 갖는 **속성 전용 테이블** | ✅ |
| 7 | 편의시설은 다양한 카테고리가 존재 | `facility.category VARCHAR(32) NOT NULL` — **컬럼은 있으나 값 집합 미확정** | ⚠️ → [§4-13](#4-미반영-항목-백로그) |
| 8 | 간선은 야외인지 실내인지 여부를 가진다 | `edge.is_indoor BOOLEAN NOT NULL` ([DATA_MODEL.md](DATA_MODEL.md) §2). Notion 명세대로 **간선이 실내/실외를 판단**하며 `node`에는 indoor 필드가 없다 | ✅ |
| 9 | 간선은 계단 / 엘리베이터 / 일반 도보 경로일 수 있다 | `EdgeType`: `CORRIDOR`, `OUTDOOR_PATH`, `STAIR`, `ELEVATOR`, `DOOR` ([DATA_MODEL.md](DATA_MODEL.md) §3) | ✅ |
| 10 | 간선 가중치를 그때그때 계산할지, 미리 계산해 데이터 모델에 포함할지 고민 | **사전 계산으로 확정.** `edge.weight DOUBLE PRECISION NOT NULL`(미터 기반) 저장 + 조회 시 [ROUTING.md](ROUTING.md) §2 모드별 배수만 적용 | ✅ 결정 완료 |
| 11 | 라우팅 — 최단 경로 / 비 회피 / 계단 회피 3옵션 | `RoutingMode: SHORTEST / INDOOR_PREFERRED / STAIR_AVOIDANCE` ([ROUTING.md](ROUTING.md) §1) + 모드별 가중치 배수표 §2 | ✅ |
| 12 | 검색은 자동완성을 지원해야 한다 | [SEARCH.md](SEARCH.md) 전체 + `GET /api/search/autocomplete` ([API.md](API.md) §1) | ✅ |
| 13 | 유사 검색어로 검색해도 결과적으로 하나의 노드를 알려주어야 한다 (`T501`, `T동 501호`, `컴퓨터공학과 사무실` → 하나) | [SEARCH.md](SEARCH.md) §3 `TokenGenerator`가 색인 시점에 동의어를 펼치고(ES synonym filter 미사용, 단일 진실 원천), §5 자동완성이 **`node_id` 기준 distinct + weight 정렬** | ✅ |

> §1-13 관련: [SEARCH.md](SEARCH.md) §3 예시는 `전자공학과 사무실`, Notion 예시는 `컴퓨터공학과 사무실`이다. 규칙은 동일하고 예시 문자열만 다르므로 불일치가 아니다.

---

## §2. Figma 화면 인벤토리 (40프레임)

프레임명은 Figma 원본 그대로 사용한다(추후 diff 가능). `온보딩`은 서로 다른 5개 프레임이 같은 이름을 쓰므로 순번으로 구분한다.

| 플로우 | 프레임 |
|--------|--------|
| 진입 (6) | `스플래시`, `온보딩` ×5 |
| 홈/캠퍼스맵 (5) | `홈`, `홈_즐겨찾기`, `홈_시설`, `홈_겹쳐진 마커 클릭 시`, `홈_겹쳐진 즐겨찾기 클릭 시` |
| 검색 (3) | `검색`, `검색_결과`, `검색_결과_시설 클릭 시` |
| 편의시설 (4) | `편의시설`, `편의시설_카페`, `편의시설_즐겨찾기 해제`, `편의시설_시설 클릭 시` |
| 건물 (4) | `학교 건물 상세보기`, `학교 건물 상세보기_하단으로 스크롤 시`, `건물 내부 지도`, `건물 내부 지도_강의실 선택 시` |
| 길찾기 (6) | `길 찾기_출발지/도착지 입력`, `길 찾기_경로 선택`, `길 찾기_옵션 선택`, `길 찾기_경로 보기`, `길 찾기_경로 보기_주의`, `길 찾기_전체 경로` |
| 길 안내 (4) | `길 안내_걷기`, `길 안내_계단`, `길 안내_엘리베이터`, `길 안내_출입구` |
| 주변상권 (2) | `주변상권`, `주변상권_시설 클릭 시` |
| 마이페이지 (6) | `마이페이지`, `마이페이지_즐겨찾기 목록`, `마이페이지_즐겨찾기 목록_시설 클릭 시`, `마이페이지_기본 출발지 설정`, `마이페이지_기본 출발지 설정_검색 시`, `마이페이지_기본 출발지 설정_선택 시` |

**전역 내비게이션** — `Navigation bar` 5탭: 캠퍼스맵 · 길찾기 · 편의시설 · 주변상권 · MY

**주요 컴포넌트**

| 분류 | 컴포넌트 |
|------|----------|
| 입력·필터 | `search bar`, `chip`(홈 필터: 즐겨찾기·열람실·식당·카페·편의점), `chip_option`(라우팅 모드 3종), `navigation input_start`, `navigation input_end`, `exchange`(출발↔도착 스왑) |
| 지도 | `marker`, `marker_start point`, `marker_user point`, `marker_shine`, `map_stairs`, `map_elevator`, `floors`(층 선택기), `room`, `stair`, `door` |
| 목록·상세 | `search list`, `facility`, `facility list_facility`, `facility category`, `facility category_list`, `facility info`, `building info`, `header_buliding`(원문 오타) |
| 경로 | `path`(경로 후보 카드), `path info`(경로 상세 시트), `move info`(턴바이턴 안내 카드), `time` |
| 공통 | `header`, `Navigation bar`, `toast`, `button_CTA`, `right arrow`, `arrow button`, `symbol logo`, `logo type`, `Status Bar - iPhone`, `Home Indicator` |

---

## §3. 화면 ↔ API 매핑표

상태: `✅ 충족` / `⚠️ 부분` / `❌ 없음`

| 화면 | 필요 데이터 | 대응 엔드포인트 | 상태 |
|------|------------|----------------|------|
| `스플래시`, `온보딩` ×5 | 없음 (클라 전용) | — | ✅ 백엔드 무관 |
| `홈` | 지도 뷰포트 내 장소 마커 목록 | 없음 | ❌ [§4-11](#4-미반영-항목-백로그) |
| `홈` (chip 필터) | 카테고리별 장소 목록 (열람실·식당·카페·편의점) | 없음 | ❌ [§4-6](#4-미반영-항목-백로그) |
| `홈_즐겨찾기` | 즐겨찾기 목록 | 프론트 로컬 상태 + `GET /api/nodes/{nodeId}` | ✅ 프론트 담당 [§4-1](#4-미반영-항목-백로그) |
| `홈_시설` | 카테고리 필터 결과 마커 | 없음 | ❌ [§4-6](#4-미반영-항목-백로그) |
| `홈_겹쳐진 마커 클릭 시` | 동일 위경도 노드 다건 목록 | 없음 (모델은 지원 — `node.floor`) | ⚠️ 데이터 모델 ✅ / 조회 API ❌ |
| `홈_겹쳐진 즐겨찾기 클릭 시` | 위 + 즐겨찾기 상태 | 즐겨찾기는 프론트 / 목록 조회 API는 없음 | ⚠️ 즐겨찾기 ✅ / 조회 API ❌ |
| `검색` (최근 검색한 장소) | 최근 검색 이력 | 프론트 로컬 저장 | ✅ 프론트 담당 [§4-3](#4-미반영-항목-백로그) |
| `검색_결과` | 자동완성 결과 목록 | `GET /api/search/autocomplete` | ✅ |
| `검색_결과_시설 클릭 시` | 장소 상세(이름·설명·사진·편의시설 뱃지·주 출입구·운영시간) + 출발/도착 지정 | `GET /api/nodes/{nodeId}` | ⚠️ 이름·출입구 ✅ / 사진 ❌ [§4-5] · 운영시간 ❌ [§4-4] · 부속 편의시설 집계 ❌ [§4-6] |
| `편의시설` (카테고리 그리드 9종) | 카테고리 목록 | 없음 | ❌ [§4-6](#4-미반영-항목-백로그), enum 미확정 [§4-13] |
| `편의시설_카페` | 카테고리별 시설 목록 + 위치(`R동 홍문관 로비층`) + 운영시간 + 썸네일 | 없음 | ❌ [§4-6](#4-미반영-항목-백로그) |
| `편의시설_즐겨찾기 해제` | 즐겨찾기 토글 | 프론트 로컬 상태 | ✅ 프론트 담당 [§4-1](#4-미반영-항목-백로그) |
| `편의시설_시설 클릭 시` | 시설 상세 + 지도 위치 | `GET /api/nodes/{nodeId}` | ⚠️ 부분 |
| `학교 건물 상세보기` | 건물명·설명·사진 2장·부속 편의시설 뱃지(`프린터 2`,`PC실 1`)·주 출입구(`정문(1층), 후문(지하1층)`)·운영시간 | `GET /api/nodes/{nodeId}` (`entrances[].name` 제공) | ⚠️ 출입구 ✅ / 나머지 ❌ |
| `학교 건물 상세보기_하단으로 스크롤 시` | 부속 편의시설 카드 목록(호실·운영상태) | 없음 | ❌ [§4-6](#4-미반영-항목-백로그) |
| `건물 내부 지도` | 층 선택기(1~6)·층별 도면 geometry·호실 폴리곤·화장실/계단/엘베 아이콘 | 없음 (`context.buildingNodeId`/`floor` 키만 제공) | ❌ [§4-8](#4-미반영-항목-백로그) |
| `건물 내부 지도_강의실 선택 시` | 호실 상세 + 출발/도착 지정 | `GET /api/nodes/{nodeId}` | ⚠️ 상세 ✅ / 도면 ❌ |
| `길 찾기_출발지/도착지 입력` | 출발·도착 장소 지정, 스왑 | `GET /api/route?fromNodeId=&toNodeId=` | ✅ |
| `길 찾기_옵션 선택` | 라우팅 모드 3종 | `mode=SHORTEST\|INDOOR_PREFERRED\|STAIR_AVOIDANCE` | ✅ (라벨 매핑은 [API.md](API.md) §2 참조) |
| `길 찾기_경로 선택` | **경로 후보 3개** 각각 소요·거리·실내%·계단/엘베 횟수 | `GET /api/route` → `routes[]` (후보별 `mode`·소요·거리·계단/엘베·`summary.indoorPercent`) | ✅ (`실내 n%`는 [§4-9](#4-미반영-항목-백로그)에서 해결) |
| `길 찾기_경로 보기` | 경로 요약 + step 목록 + 지도 폴리라인 | `GET /api/route` (`summary`·`polyline`·`steps`) | ✅ |
| `길 찾기_경로 보기_주의` | 혼잡도 경고 토스트 + 경로 카드 `!` 배지 | `summary.elevatorCongested` + 엘리베이터 `FLOOR_CHANGE`의 `meta.congested`·`context.buildingName` | ✅ (시간표 규칙, [§4-10](#4-미반영-항목-백로그)) |
| `길 찾기_전체 경로` | 경로 전체 지도 auto-fit | `summary.bound` | ✅ |
| `길 안내_걷기` | 도보 step 안내, 현재 위치 마커 | `steps[]` + `TURN_LEFT`/`TURN_RIGHT` (**실외 회전만**) | ✅ 계약 확정 — 실내 회전 [§5-2](#5-source-간-불일치--확정-설계와의-충돌)·현재 위치 [§5-3] 은 **미제공으로 확정** |
| `길 안내_계단` | 층 이동 안내 | `FLOOR_CHANGE` + `meta.transport="STAIR"` | ✅ |
| `길 안내_엘리베이터` | 층 이동 안내 | `FLOOR_CHANGE` + `meta.transport="ELEVATOR"` | ✅ |
| `길 안내_출입구` | 건물 진입/이탈 안내 | `ENTER_BUILDING` / `EXIT_BUILDING` | ✅ |
| `주변상권` | 교외 상점 목록 + 주소 + 카테고리 필터(`All`/`식당`/`술집`) + 운영시간 + 썸네일 | 없음 | ❌ [§4-7](#4-미반영-항목-백로그) |
| `주변상권_시설 클릭 시` | 상점 상세 | 없음 | ❌ [§4-7](#4-미반영-항목-백로그) |
| `마이페이지` | 기본 출발지 + 즐겨찾기 목록 | 프론트 로컬 상태 + `GET /api/nodes/{nodeId}` | ✅ 프론트 담당 [§4-1](#4-미반영-항목-백로그), [§4-2] |
| `마이페이지_즐겨찾기 목록` / `_시설 클릭 시` | 즐겨찾기 CRUD | 프론트 로컬 상태 | ✅ 프론트 담당 [§4-1](#4-미반영-항목-백로그) |
| `마이페이지_기본 출발지 설정` / `_검색 시` / `_선택 시` | 검색 + 기본 출발지 저장 | 검색은 `GET /api/search/autocomplete`, 저장은 프론트 로컬 | ✅ 프론트 담당 [§4-2](#4-미반영-항목-백로그) |

**요약**: 40개 화면을 33개 행으로 묶어 대조 — `✅` 16 · `⚠️ 부분` 7 · `❌ 없음` 10.

`✅` 16건의 내역: 백엔드 계약으로 충족 9건 + **프론트 전담 확정** 6건(백엔드 지원이 애초에 불필요) + 백엔드 무관 1건(스플래시·온보딩).

길찾기·길안내 코어 플로우(`길 찾기_*` 6화면, `길 안내_*` 4화면)는 다중 경로 후보 반영과 실내 회전·현재 위치 미제공 확정으로 **계약이 모두 확정**되었다. `길 찾기_경로 선택`의 실내 비율과 `길 찾기_경로 보기_주의`의 혼잡도 경고도 계약을 정했으며, #13의 현행 거리·시간·장소 모델 통합은 구현·검증 후 배포한다.

남은 미충족은 **장소 부가 정보(운영시간·이미지·카테고리별 조회)**, **주변상권**, **층별 도면**, **뷰포트 조회** 4개 덩어리에 집중되며, 모두 §4 백로그로 이어진다.

---

## §4. 미반영 항목 (백로그)

14건 중 **4건 해결 · 1건 부분 해결 · 9건 미결**. 미결 항목에는 설계안을 쓰지 않는다 — 필요한 결정만 적는다.

번호는 **고정 ID**다. 해결되어도 재사용·재배치하지 않는다(다른 문서가 `§4-9`, `§4-14` 형태로 참조 중).

| # | 상태 | 항목 | 출처 | 근거 (화면/문장) | 영향 범위 | 결정 내용 / 필요한 결정 |
|---|------|------|------|----------------|----------|------------------------|
| 1 | ✅ **해결** | **즐겨찾기** | Figma | `홈_즐겨찾기`, `마이페이지_즐겨찾기 목록`, `편의시설_즐겨찾기 해제`, 모든 상세 카드의 토글 아이콘 | 없음 (백엔드 무관) | **프론트엔드 전담 확정** (2026-07-30). 백엔드는 `nodeId` 기반 조회만 제공하고 사용자를 식별하지 않는다 → 사용자 인증 **비대상** |
| 2 | ✅ **해결** | **기본 출발지** | Figma | `마이페이지_기본 출발지 설정` 3화면, "길찾기 시 기본으로 사용해요" | 없음 (백엔드 무관) | **프론트 로컬 저장 확정** (2026-07-30). 선택은 `GET /api/search/autocomplete`로, 저장은 프론트가 담당 |
| 3 | ✅ **해결** | **최근 검색한 장소** | Figma | `검색` 상단 섹션 | 없음 (백엔드 무관) | **프론트 로컬 저장 확정** (2026-07-30) |
| 4 | 미결 | **운영 시간 / 운영 상태** | Figma | `운영 중`·`22:00에 운영 종료`·`08:00 - 22:00`·`운영 종료`·`연중무휴` — 건물 상세·편의시설·주변상권·마이페이지 | `facility.properties` + 응답 DTO | 현재는 `facility.properties` JSONB에 임시로 둔다. 정식 컬럼/별도 테이블 여부와 요일별·공휴일 예외 표현 범위 |
| 5 | 미결 | **장소 이미지 / 썸네일** | Figma | 건물 상세 2장, 편의시설·주변상권 리스트 썸네일, **이미지 없을 때 아이콘 플레이스홀더 상태 존재** | `facility.properties` + 스토리지 | 현재는 `facility.properties` JSONB. URL 필드만 둘지 / 이미지 서버·CDN 도입 여부 |
| 6 | 미결 | **카테고리별 장소 목록 조회 API** | Figma | `편의시설` 9종 그리드 → `편의시설_카페`, `홈` chip 필터, `학교 건물 상세보기` 부속 시설 집계 | [API.md](API.md) §1 확장 | 검색 API 확장 vs 별도 목록 API. 정렬·페이징 기준 |
| 7 | ⚠️ **부분 해결** | **주변상권 (교외 상점)** | Figma | `주변상권` 2화면 — 카미야·율촌 등, 주소 `서울 마포구 서교동`, 필터 `All/식당/술집` | [DATA_MODEL.md](DATA_MODEL.md) §2 `facility` | **구조는 확보** (2026-07-30) — `facility.on_campus = false`로 표현하고 노드가 좌표·이름을 갖는다. 해당 노드는 간선이 없어 라우팅 대상이 아니다. **남은 미결**: 주소·운영시간·이미지 속성(§4-4·§4-5에 종속)과 목록 조회 API(§4-6) |
| 8 | 미결 | **건물 내부 도면 데이터** | Figma | `건물 내부 지도` 2화면 — 층 선택기 1~6, 호실 폴리곤(`502`,`507`,`507-1`), 화장실/계단/엘베 아이콘 | 신규 도메인 | 도면 geometry를 백엔드가 제공할지, 클라 에셋으로 둘지. 현 [API.md](API.md)는 `(buildingNodeId, floor)` 키만 주고 에셋은 클라 책임으로 선언 |
| 9 | ✅ **해결** | **경로 요약 `실내 40%` 지표** | Figma | `길 찾기_경로 선택`·`_경로 보기` 카드 | [API.md](API.md) §2 `summary.indoorPercent` | **거리 기준으로 확정** (2026-10-01). 실내 보행 거리 / 전체 보행 거리 × 100을 반올림한 정수. 엘리베이터 제외, 계단 포함. 보행 거리가 0이면 0. 동일 장소 판정과 구분 |
| 10 | ✅ **해결** | **혼잡도 경고** | Figma | `길 찾기_경로 보기_주의` 토스트 "홍문관 엘리베이터 혼잡으로 대기가 생길 수 있어요", 경로 카드 `!` 배지 | [API.md](API.md) §2 `summary.elevatorCongested`·`meta.congested` | **정적 시간표 규칙으로 확정** (2026-10-01). 평일 9시~18시 각 정각 10분 전부터 정각 직전까지(`[HH:50, HH+1:00)`)를 혼잡으로 보고, 서울 시간의 엘리베이터 도착 예상 시각(요청 시각 + 앞선 모든 구간의 예상 이동 시간)으로 판정한다. 앞선 계단·엘리베이터 대기·탑승까지 포함하고 현재 탑승 시간은 제외한다. 토·일은 제외하며 공휴일 예외는 없다. ELEVATOR meta에만 congested를 제공하고 STAIR에서는 생략한다. 실시간 데이터가 아니므로 [../DRAFT.md](../DRAFT.md) §1.1 실시간 비대상 선언과 충돌하지 않는다. 경로 탐색에는 반영하지 않는다 |
| 11 | 미결 | **뷰포트 기반 마커 조회** | Figma | `홈`, `홈_시설` — 지도 영역 내 장소 마커 | [API.md](API.md) §1 확장 | bound 파라미터 조회 API 신설 여부. 마커 밀도 제한 |
| 12 | 미결 | **동 코드 표기 규칙** | Figma | `T동 제4공학관`, `A동 인문사회관 1층`, `H동 중앙도서관 3층` — 거의 모든 화면 | [DATA_MODEL.md](DATA_MODEL.md) §1 `display_name` 규칙 | 현 규칙은 `"{parent.name} {room_number}호"` 하나뿐. 동 코드(T/R/A/H/L/G/B/S/Z1…)는 `NodeAlias`로만 존재하고 표시 규칙이 없음. `{건물} {층}층` 포맷도 미정의 |
| 13 | 미결 | **편의시설 카테고리 enum 확정** | **Notion** + Figma | Notion "편의시설은 다양한 카테고리가 존재" / Figma 9종 확정: 식당·카페·편의점·열람실·PC실·프린터기·도서 반납기·흡연 구역·기타 | [DATA_MODEL.md](DATA_MODEL.md) §1 `category`, §3 enum | `category VARCHAR(32)`의 값 집합 확정. Figma 9종 + 기존 주석값(`OFFICE`/`LECTURE_HALL`/`RESTAURANT`)의 통합 방식 → [§5-5](#5-source-간-불일치--확정-설계와의-충돌) |
| 14 | ✅ **해결** | **간선의 실내/실외 플래그** | **Notion** | "간선은 야외인지 실내인지 여부를 가지고 있다" (2회 명시) | [DATA_MODEL.md](DATA_MODEL.md) §2, [ROUTING.md](ROUTING.md) §4·§5, [API.md](API.md) §2 | **Notion 명세대로 확정** (2026-07-30). `edge.is_indoor` 추가, **`node.is_indoor` 및 `idx_node_floor_indoor` 제거**. 실내/실외는 지점이 아닌 구간의 성질이고, `edge_type`(이동 수단)과 직교하는 축이라 타입만으로는 옥외 계단·실외 통로를 표현할 수 없기 때문. 전이·회전 억제·`polyline[].indoor`·`context.indoor` 전부 간선 기준으로 재정의 |

---

## §5. Source 간 불일치 / 확정 설계와의 충돌

6건 중 **3건 해결 · 1건 부분 해결 · 2건 미결.** 미결 항목은 결론을 내리지 않고 선택지만 제시한다.

### 5-1. 다중 경로 후보 ✅ 해결 (2026-07-30)

- **Figma**: `길 찾기_경로 선택`이 경로 **3개를 동시에** 제시. 각 카드에 소요시간·거리·`실내 40%`·`계단 2곳`/`엘리베이터 1회`·경고 배지. `길 찾기_옵션 선택`은 필터를 좁혀 1개만 남은 상태.
- **결정**: Figma 요구를 수용해 `GET /api/route`가 **모드별 경로 후보를 배열로 반환**하고, 각 후보가 자신의 `mode`를 보유한다.
  - 순서 고정: `SHORTEST` → `INDOOR_PREFERRED` → `STAIR_AVOIDANCE`
  - 동일 경로여도 **병합하지 않음** (후보마다 모드 라벨이 필요)
  - `mode` 파라미터는 **선택적 필터**로 존치 — 생략 시 3개, 지정 시 1개. 응답은 항상 배열
  - 일부 모드 실패 시 그 원소만 생략, **전 모드 실패 시 404**
  - `entranceLabel`·`nodeId`는 후보별로 독립 (모드에 따라 최적 입구가 갈림)
- **반영 위치**: [API.md](API.md) §2 `routes[]` 계약 / [ROUTING.md](ROUTING.md) §6 `RouteService`
- **남은 것**: 없음. 후보 카드의 `실내 40%` 지표는 [§4-9](#4-미반영-항목-백로그)에서 해결(2026-10-01).

### 5-2. 실내 회전 지시 ✅ 해결 (2026-07-30)

- **Figma**: `길 안내_걷기`의 `move info` 카드 — **"엘리베이터에서 내려 왼쪽 복도로 30m 이동"**. 명백한 실내 좌회전 지시.
- **결정**: **실내 회전은 고려하지 않는다.** 기존 정책을 그대로 확정한다 — `TURN_LEFT`/`TURN_RIGHT`는 회전 지점의 **진입·진출 간선이 둘 다 실외**(`edge.is_indoor = false`)일 때만 생성한다(4차 결정으로 판정 기준이 노드에서 간선으로 바뀌었다 → [§4-14](#4-미반영-항목-백로그)). Figma의 해당 문구는 백엔드가 제공하지 않는다.
- **근거**: 실내 회전을 생성하려면 복도 그래프의 노드 밀도와 방위 정밀도를 크게 올려야 하는데, 이는 데이터 입력 비용을 감당 범위 밖으로 밀어낸다. 실내 구간은 회전 대신 `FLOOR_CHANGE`·`ENTER_BUILDING`/`EXIT_BUILDING` 전환 step과 `road`(복도명)·거리로 안내한다.
- **반영 위치**: [ROUTING.md](ROUTING.md) §5 실내 회전 무시 규칙 / [PLAN.md](PLAN.md) Context "회전 지시" / [ARCHITECTURE.md](ARCHITECTURE.md) 회전 지시 규칙 — 모두 **기존 서술 그대로 유지**(변경 없음).

### 5-3. 현재 위치 출발 ✅ 해결 (2026-07-30)

- **Figma**: `길 찾기_경로 보기_주의` step 목록 **"현재 위치 → Z1동 앞"**, `길 안내_*` 4화면의 `marker_user point`.
- **결정**: **현재 위치 출발은 존재하지 않는다.** 출발·도착은 모두 `nodeId`로만 지정하며, 좌표를 출발점으로 받는 파라미터를 두지 않는다. [../DRAFT.md](../DRAFT.md) §1.1의 실시간 위치 비대상 선언이 그대로 유효하다.
- **귀결**: Figma의 `marker_user point`와 "현재 위치" step은 백엔드 계약에 대응물이 없다. 클라이언트가 현재 위치에서 출발하는 UX를 원하면 **가장 가까운 노드를 클라이언트가 골라 `fromNodeId`로 변환**해야 한다 — 백엔드는 그 변환을 제공하지 않는다.
- **반영 위치**: [API.md](API.md) §2 파라미터(`fromNodeId`/`toNodeId`만) / [ROUTING.md](ROUTING.md) §6 — 모두 **기존 계약 그대로 유지**(변경 없음).

### 5-4. 연결통로(구름다리) ⚠️

- **Figma**: `길 찾기_경로 보기_주의` step — **"구름 다리 이동 — Z1동 → 홍문관 2층"**. 건물 간 공중 연결통로가 독립된 이동 수단으로 표현됨.
- **현 확정 설계**: [DATA_MODEL.md](DATA_MODEL.md) §3 `EdgeType`에 해당 종류 없음(`CORRIDOR`로 뭉뚱그려짐). "3층 연결통로"는 `node_type = ENTRANCE`인 노드의 `name`으로만 존재.
- **선택지**: (a) `EdgeType`에 `BRIDGE`(또는 `SKYWALK`) 추가 — enum 확정 변경 (b) `edge.properties.corridorName`으로 표현하고 step 문구만 파생 (c) 현행 유지.

### 5-5. 편의시설 카테고리 ⚠️

- **Notion**: "편의시설은 다양한 카테고리가 존재" — 추상적 요구만.
- **Figma**: `편의시설` 화면이 **9종 확정** — 식당 · 카페 · 편의점 · 열람실 · PC실 · 프린터기 · 도서 반납기 · 흡연 구역 · 기타.
- **현 확정 설계**: `category VARCHAR(32) NULL` + 주석 `OFFICE | LECTURE_HALL | RESTAURANT ...` — enum 미확정.
- **선택지**: (a) Figma 9종을 `FacilityCategory` enum으로 확정하고 기존 주석값을 흡수 (b) 검색용 `category`와 편의시설 그리드용 카테고리를 분리 (c) `기타`를 어떻게 다룰지 별도 결정.

### 5-6. 주변상권 ⚠️ 부분 해결 (2026-07-30)

- **Notion**: 캠퍼스 지도만 전제. 교외 상권 언급 없음.
- **Figma**: `주변상권` 탭이 5개 전역 탭 중 하나. 캠퍼스 밖 상점(주소 `서울 마포구 서교동`).
- **현 설계**: 5차 재설계로 **담을 자리는 생겼다** — `facility.on_campus = false` + 노드가 좌표·이름 보유([§4-7](#4-미반영-항목-백로그)).
- **남은 선택지**: (a) 교외 데이터를 직접 적재·관리 (b) 외부 로컬 API(카카오/네이버) 연동으로 백엔드 도메인 밖 처리 (c) 주소 필드를 `facility.properties`에서 정식 컬럼으로 승격할지.

---

## §6. 문서-현실 드리프트 (기록 전용)

`.claude` 문서는 **목표 상태**를 기술하며, 현재 코드베이스는 대부분 미적용 상태다. 본 검증에서는 **기록만 하고 코드·설정은 수정하지 않는다.**

| 대상 | 문서 명세 | 실제 상태 |
|------|----------|----------|
| `build.gradle` | JPA·ES·PostgreSQL·Flyway·Testcontainers 의존성 ([INFRASTRUCTURE.md](INFRASTRUCTURE.md) 1) | ❌ 미적용 — `spring-boot-starter-webmvc` + Lombok + test starter만 |
| `application.yml` | datasource·jpa·flyway·elasticsearch 설정 ([INFRASTRUCTURE.md](INFRASTRUCTURE.md) 3) | ❌ 미적용 — `spring.application.name: map`만 |
| `docker-compose.yml` | postgres:16 **+ elasticsearch:8.13.0** ([INFRASTRUCTURE.md](INFRASTRUCTURE.md) 2) | ⚠️ untracked로 존재하나 **Elasticsearch 서비스 없음** (postgres만) |
| `db/migration/V1__init.sql` | node·edge·node_alias·facility + 인덱스 | ✅ untracked로 존재하며 [DATA_MODEL.md](DATA_MODEL.md) §1·§2 DDL과 일치. 4차(`edge.is_indoor`)·5차(Node 중심 재설계) 결정이 모두 반영됐다. **아직 적용 전 마이그레이션이므로 V1을 직접 수정**했다 — 이미 DB에 적용한 환경이 있다면 볼륨을 지우고 재기동해야 한다 |
| `db/migration/V2__seed.sql` | 시드 데이터 ([DATA_MODEL.md](DATA_MODEL.md) §4) | ❌ 미생성 |
| ES 플러그인 | `analysis-nori` + `analysis-icu` 필요 ([SEARCH.md](SEARCH.md) §2) | ❌ 미해결 — vanilla 이미지 사용. [SEARCH.md](SEARCH.md)가 스스로 후속 과제로 표기 |
| Java 패키지 | [ARCHITECTURE.md](ARCHITECTURE.md) §2 전체 트리 | ❌ `MapApplication.java`만 존재 |
| 좌표 예시 | — | ⚠️ 불일치: [DATA_MODEL.md](DATA_MODEL.md) §4 시드는 더미(37.00~37.001 / 127.00~127.001), [API.md](API.md) 예시는 실제 홍대 좌표(37.5517275 / 126.9266102) |
| `CLAUDE.md` | — | ❌ 저장소에 부재 |

---

## §7. 참조 (References)

- Source 1 — Notion: [홍그와트에서 필요한 기능](https://app.notion.com/p/3ad449db63b280e6bfa8d5f1f9ca67bc)
- Source 2 — Figma: [홍그와트](https://www.figma.com/design/wBmdGsOm57yQ6K7dRYhfxT/홍그와트?node-id=0-1)
- 인덱스·확정 결정: [PLAN.md](PLAN.md)
- 원본 설계 초안 및 범위 선언: [../DRAFT.md](../DRAFT.md) §1.1
