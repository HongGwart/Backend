# ARCHITECTURE.md — 시스템 청사진 (참조 전용)

> 이 파일은 **참조 전용**입니다. 작업 단위(목표·선행조건·변경 파일·구현·검증) 절차는 [PLAN.md](PLAN.md) 인덱스의 각 영역 파일을 참고하세요.

---

## Context

본 시스템은 [DRAFT.md](../DRAFT.md)의 설계 초안을 바탕으로 사용자의 결정사항을 반영한 **Spring Boot 기반 교내 시설 길찾기 백엔드**다. 현재 백엔드는 Spring Boot 4.0.6 / Java 21 환경의 빈 프로젝트(`MapApplication.java`만 존재) 상태이며, DRAFT 대비 다음 핵심 차이를 반영한다.

- **장소 모델 변경**: `Place.entranceNodeId`(1:1) → `PlaceEntrance` 조인 테이블(1:N). 하나의 장소가 정문/후문/연결통로 등 여러 출입 노드를 가질 수 있다.
- **Building 엔티티 통합**: 별도 `Building` 테이블 폐기. `Place.kind = BUILDING | ROOM | FACILITY`로 통합하고 `parent_place_id`로 강의실↔건물 관계 표현. 별칭은 `PlaceAlias` 단일 테이블.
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
| 인증 | **없음 (1차 프로토타입)** | 운영 전 반드시 추가 |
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
│   ├── place/             # Place, PlaceAlias, PlaceEntrance, PlaceKind
│   ├── graph/             # Node, Edge, NodeType, EdgeType
│   └── common/            # 공통 enum, 값 객체
├── search/
│   ├── api/               # SearchController, DTO
│   ├── service/           # SearchService(인터페이스), ESSearchService
│   ├── indexer/           # PlaceIndexer (트랜잭션 이벤트 리스너)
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
- **검색 ↔ 그래프**: `Place ─< PlaceEntrance >─ Node`. 사용자는 Place를 검색·선택하고, 라우팅 서비스가 PlaceEntrance의 다중 node_id 집합을 가상 노드로 묶어 Dijkstra를 수행한다.
- **검색 색인 동기화**: Place 트랜잭션 커밋 후 `PlacePersistedEvent` → `PlaceIndexer` → ES upsert (동기).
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
