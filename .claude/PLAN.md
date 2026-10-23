# PLAN.md — 교내 시설 길찾기 시스템 (인덱스)

## Context

[DRAFT.md](../DRAFT.md) 설계 초안을 사용자 결정에 맞춰 확정한 Spring Boot 백엔드의 구현 인덱스. 핵심 변경점은 다음과 같다.

- **Node 중심 모델**: `place`/`place_alias`/`place_entrance` 3테이블 폐기. `Node`가 검색·라우팅의 단일 단위이고, 포함 관계는 `node.parent_node_id` 자기참조로 표현한다. 출입구는 `node_type = ENTRANCE`인 자식 노드다.
- **편의시설 분리**: 편의시설·교외 상점은 `facility` 테이블이 `node_id` FK로 노드를 참조하는 속성 전용 구조. 별칭은 `NodeAlias`.
- **검색 모드**: `SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE` (단일 선택). 휠체어 모드는 비대상.
- **검색엔진**: Elasticsearch. `SearchService` 인터페이스로 구현체 교체 가능.
- **회전 지시**: 실외만 생성, 실내 회전은 제외.

상세 설계는 [ARCHITECTURE.md](ARCHITECTURE.md), 영역별 작업 절차는 아래 인덱스의 각 파일을 참조한다.

---

## 파일 인덱스

| 파일 | 한 줄 요약 |
|------|------------|
| [ARCHITECTURE.md](ARCHITECTURE.md) | 패키지 구조·도메인 경계·기술 스택의 전체 청사진(참조 전용) |
| [INFRASTRUCTURE.md](INFRASTRUCTURE.md) | Spring Boot 의존성·docker-compose·application.yml·Flyway V1 초기 설정 |
| [DATA_MODEL.md](DATA_MODEL.md) | Node/NodeAlias/Edge/Facility 스키마·JPA 매핑·시드 데이터 |
| [ROUTING.md](ROUTING.md) | 인메모리 그래프·Dijkstra·가중치 모드·실내 회전 무시 step 추출 |
| [SEARCH.md](SEARCH.md) | Elasticsearch 색인·토큰 생성 규칙·트랜잭션 커밋 후 동기 색인 |
| [API.md](API.md) | 검색·라우팅·관리자 REST API 계약 및 컨트롤러 |
| [SPEC_ALIGNMENT.md](SPEC_ALIGNMENT.md) | Notion·Figma 대조 결과 및 화면↔API 추적(참조 전용) |

원본 설계: [../DRAFT.md](../DRAFT.md)

---

## 구현 순서

1. **[INFRASTRUCTURE.md](INFRASTRUCTURE.md)** — 의존성·환경·Flyway V1.
2. **[DATA_MODEL.md](DATA_MODEL.md)** — 엔티티·시드.
3. **[ROUTING.md](ROUTING.md)** ↔ **[SEARCH.md](SEARCH.md)** — 두 영역은 DATA_MODEL 완료 후 병행 가능.
4. **[API.md](API.md)** — 위 영역들이 모두 끝난 뒤 컨트롤러·DTO·통합 테스트.

각 영역 파일은 자신만의 **목표 / 선행조건 / 변경 파일 / 구현 / 검증** 섹션을 가진다(ARCHITECTURE.md 제외).

---

## 보류 / 후속 항목

- `/api/admin/**` 보호(Spring Security) — 운영 전 필수. 관리자 쓰기 엔드포인트 한정이며, **사용자 인증은 비대상으로 확정**(아래 참조). `[DRAFT §9]`
- 초성 검색(`ㄱㅎㄱ` → `공학관`). `[DRAFT §9]`
- 다국어(영문 명칭). `[DRAFT §9]`
- 오타 보정(fuzzy), 형태소 분석 — ES analyzer 확장 검토. `[DRAFT §9]`
- 곡선이 급한 경우의 슬라이딩 윈도우 회전 감지([../DRAFT.md](../DRAFT.md) §5.5 개선안). `[DRAFT §5.5]`
- 관리자 GUI(편집 화면, 지도 위 노드 찍기). `[DRAFT §7]`
- 가중치 정책 튜닝(실데이터 기반). `[DRAFT §9]`
- 실시간 위치/재탐색(현 설계 범위 밖, 변경 없음). `[DRAFT §1.1]`

Figma 시안이 요구하나 현 설계에 없는 항목은 여기 중복 나열하지 않고 [SPEC_ALIGNMENT.md §4](SPEC_ALIGNMENT.md#4-미반영-항목-백로그)에서 관리한다(총 14건 중 4건 해결, 1건 부분 해결, 9건 미결).

**사용자 인증 비대상 (확정)** — 즐겨찾기·기본 출발지·최근 검색은 **프론트엔드 전담**이다. 백엔드는 `nodeId` 기반 조회만 제공하며 사용자를 식별하지 않으므로, 사용자 인증·계정 도메인을 두지 않는다. 보호가 필요한 것은 `/api/admin/**` 쓰기 엔드포인트뿐이다.

---

## Source 간 불일치 (확정 완료)

Figma 시안과 위 Context의 확정 결정이 충돌하던 3건은 **모두 결론이 났다**(2026-07-30). 상세는 [SPEC_ALIGNMENT.md §5](SPEC_ALIGNMENT.md#5-source-간-불일치--확정-설계와의-충돌).

- ✅ **다중 경로 후보 — 수용.** `/api/route`가 모드별 후보를 `routes[]`로 한 번에 반환하고 각 후보가 `mode`를 보유한다. → [API.md](API.md) §2, [ROUTING.md](ROUTING.md) §6
- ✅ **실내 회전 지시 — 미제공 확정.** 위 Context "회전 지시: 실외만 생성, 실내 회전은 제외"를 그대로 유지한다. Figma의 실내 회전 문구는 백엔드가 제공하지 않는다.
- ✅ **현재 위치 출발 — 미제공 확정.** 출발·도착은 `nodeId`로만 지정한다. [../DRAFT.md](../DRAFT.md) §1.1의 실시간 위치 비대상 선언이 유효하며, `marker_user point`에 대응하는 계약은 없다.

화면과 백엔드 계약의 나머지 차이는 전부 [SPEC_ALIGNMENT.md §4](SPEC_ALIGNMENT.md#4-미반영-항목-백로그) 백로그로 관리한다.
