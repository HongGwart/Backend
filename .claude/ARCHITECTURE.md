# ARCHITECTURE.md — 시스템 청사진 (참조 전용)

> 이 파일은 **참조 전용**입니다. 작업 단위(목표·선행조건·변경 파일·구현·검증) 절차는 [PLAN.md](PLAN.md) 인덱스의 각 영역 파일을 참고하세요.

---

## Context

본 시스템은 [DRAFT.md](../DRAFT.md)의 설계 초안을 바탕으로 사용자의 결정사항을 반영한 **Spring Boot 기반 교내 시설 길찾기 백엔드**다. 현재 백엔드는 Spring Boot 4.0.6 / Java 21 환경의 빈 프로젝트(`MapApplication.java`만 존재) 상태이며, DRAFT 대비 다음 핵심 차이를 반영한다.

- **Node 중심 모델**: `place`/`place_alias`/`place_entrance` 3테이블 폐기. `Node`가 검색·라우팅의 단일 단위이며, 포함 관계(건물 ⊃ 출입구·강의실)는 `node.parent_node_id` 자기참조로 표현한다.
- **편의시설 분리**: 편의시설·교외 상점은 `facility` 테이블이 `node_id` FK로 노드를 참조하는 **속성 전용** 구조. 이름·좌표·검색은 노드가 갖는다. 별칭은 `NodeAlias` 단일 테이블.
- **검색 모드 추가**: `SHORTEST | INDOOR_PREFERRED | STAIR_AVOIDANCE` 세 모드(단일 선택). ACCESSIBLE(휠체어) 모드는 본 프로젝트에서 다루지 않음.
- **검색엔진**: Elasticsearch 채택. 단, `SearchService` 인터페이스를 두어 구현체 교체 가능 구조.
- **회전 지시 규칙**: 실외 경로에서만 회전 step 생성, 실내 회전은 지시에서 제외.

목적: DRAFT가 정의한 검색·길찾기 도메인을 구현 가능한 코드 단위로 분해하고, 진행 순서·파일 구조·API 계약·검증 방법을 확정한다.

---

## 1. 기술 스택

| 영역 | 선택 | 비고 |
|------|------|------|
| 프레임워크 | Spring Boot 4.0.6 / Java 21 | 현 build.gradle 유지 |
| ORM | Spring Data JPA + Hibernate | `@JdbcTypeCode(SqlTypes.JSON)`으로 JSONB 매핑 |
| DB | PostgreSQL | JSONB 컬럼 사용 |
| 마이그레이션 | Flyway | `src/main/resources/db/migration/` |
| 좌표계 | `double lat/lng` (PostGIS 미사용) | Haversine으로 거리 계산 |
| 검색엔진 | Elasticsearch | `SearchService` 인터페이스 + ES 구현체 |
| 그래프 | 기동 시 인메모리 인접 리스트 적재 | 데이터 변경 시 갱신 |
| 인증 | **사용자 인증 비대상 (확정)** | 개인화(즐겨찾기·기본 출발지·최근 검색)가 전부 프론트 담당이라 서버가 사용자를 식별할 필요가 없음. `/api/admin/**` 보호만 후속 과제 |
| 로컬 환경 | docker-compose (PG + ES) | 프로젝트 루트 `docker-compose.yml` |

세부 의존성 목록은 [INFRASTRUCTURE.md](INFRASTRUCTURE.md)를 참조한다.

---

## 2. 패키지 구조

```
com.honggwart.map
├── MapApplication.java
├── config/
│   ├── ElasticsearchConfig.java
│   └── JpaConfig.java
├── domain/
│   ├── node/              # Node, NodeAlias, NodeType
│   ├── graph/             # Edge, EdgeType
│   ├── facility/          # Facility, FacilityCategory
│   └── common/            # 공통 enum, 값 객체
├── search/
│   ├── api/               # SearchController, DTO
│   ├── service/           # SearchService(인터페이스), ESSearchService
│   ├── indexer/           # NodeIndexer (트랜잭션 이벤트 리스너)
│   └── es/                # ES 도큐먼트, repository
├── routing/
│   ├── api/               # RouteController, DTO
│   ├── service/           # RouteService, RoutingMode
│   ├── graph/             # GraphRegistry(인메모리 그래프), GraphLoader
│   ├── algorithm/         # Dijkstra, WeightPolicy
│   └── instruction/       # StepExtractor, BearingCalculator
└── admin/
    └── api/               # AdminController (CRUD)
```

---

## 3. 영역 경계 다이어그램

```
                ┌──────────────────────┐
                │   API.md (Controller) │
                │   ─────────────────  │
                │   SearchController    │
                │   RouteController     │
                │   AdminController     │
                └─────┬───────┬───────┬─┘
                      │       │       │
              ┌───────▼─┐   ┌─▼──────▼──────┐
              │SEARCH.md│   │ ROUTING.md    │
              │ ────── │   │ ──────────    │
              │ Service │   │ Service       │
              │ Indexer │   │ GraphRegistry │
              │ ES Doc  │   │ Dijkstra      │
              └──┬──────┘   │ WeightPolicy  │
                 │          │ StepExtractor │
                 │          └─────┬─────────┘
                 │                │
                 │       ┌────────▼────────────┐
                 │       │ DATA_MODEL.md       │
                 └──────▶│ ─────────────────── │
                         │ Place / Alias /     │
                         │ Entrance / Node /   │
                         │ Edge (JPA + DDL)    │
                         └─────────┬───────────┘
                                   │
                         ┌─────────▼───────────┐
                         │ INFRASTRUCTURE.md   │
                         │ ─────────────────── │
                         │ build.gradle        │
                         │ application.yml     │
                         │ docker-compose      │
                         │ Flyway V1           │
                         └─────────────────────┘

         외부:  PostgreSQL ◀───┘
                Elasticsearch ◀── (SEARCH.md indexer + service)
```

핵심 연결 지점:
- **검색 ↔ 그래프**: 분리가 없다. 사용자가 검색·선택하는 대상이 곧 그래프의 `Node`다. 검색 노드가 `SYMBOLIC`이면 라우팅 서비스가 **자손 중 `ENTRANCE` 노드 집합**을 가상 노드로 묶어 Dijkstra를 수행한다([ROUTING.md](ROUTING.md) §4). `SYMBOLIC` 노드는 그래프에 적재하지 않는다 — 적재하면 상징 노드를 관통하는 0비용 경로가 생긴다.
- **검색 색인 동기화**: Node·NodeAlias·Facility 트랜잭션 커밋 후 `NodePersistedEvent` → `NodeIndexer` → ES upsert (동기). **`searchable = true`인 노드만** 색인한다.
- **그래프 동기화**: Node/Edge 트랜잭션 커밋 후 `GraphRegistry.reload()` 호출.

---

## 4. 영역 파일 매핑

| 영역 | 책임 | 파일 |
|------|------|------|
| 인프라 부트스트랩 | 의존성·환경·DDL 초기화 | [INFRASTRUCTURE.md](INFRASTRUCTURE.md) |
| 데이터 모델 | DDL·JPA 엔티티·시드 | [DATA_MODEL.md](DATA_MODEL.md) |
| 라우팅 | 그래프·Dijkstra·step 추출 | [ROUTING.md](ROUTING.md) |
| 검색 | ES 색인·서비스·동기화 | [SEARCH.md](SEARCH.md) |
| REST API | 검색·라우팅·관리자 컨트롤러 | [API.md](API.md) |

원본 설계 초안은 [DRAFT.md](../DRAFT.md)에 있다.
