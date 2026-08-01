# Ralph Loop Plan — 홍그와트 백엔드 구현

> ralph-loop이 매 반복마다 읽는 **단일 입력**. 정본 스펙은 `.claude/*` 이고, 이 파일은
> 실행 순서·완료 정의·루프 규약만 담는다. 스펙 상세는 각 Phase가 가리키는 `.claude/*.md`를 본다.

## Mission
`.claude/*` 설계 문서를 **단일 진실 원천**으로 삼아, Spring Boot 4.0.6 / Java 21 백엔드를
동작·검증 가능한 상태까지 구현한다. 스택: PostgreSQL 16 + Elasticsearch 8.13.0 + Flyway.
패키지 베이스: `com.honggwart.map`.

## Definition of Done (루프 종료 조건)
아래가 모두 초록불이면 종료한다.
1. `docker-compose up -d` 후 `./gradlew bootRun`이 에러 없이 기동.
2. `./gradlew test` 전체 통과 (Testcontainers 포함).
3. `GET /api/search/autocomplete?q=공학` → 후보 노드 JSON 반환.
4. `GET /api/route?fromNodeId=&toNodeId=` → `routes[]`(모드별 후보) 반환.
5. `GET /api/nodes/{id}` → 노드 상세 반환.
6. Flyway `flyway_schema_history`에 V1·V2 `success=true`.

## Ground Rules (매 반복 준수)
- **정본은 `.claude/*`** 다. 스펙 충돌 시 이 파일이 아니라 `.claude/` 문서를 따른다.
  (Notion에 경쟁 문서 "API 설계 문서"가 있으나 이번 루프의 정본은 `.claude/*`로 고정한다.)
- `.claude/*` 문서와 `V1__init.sql`은 **수정하지 않는다**(참조 전용). DDL 단일 출처는 DATA_MODEL.md.
- **범위 밖(구현 금지)**: SPEC_ALIGNMENT.md §4 미결 항목 전부 —
  운영시간·이미지(§4-4·5, `facility.properties` JSONB 유지), 카테고리 목록 API(§4-6),
  주변상권 API(§4-7), 내부 도면(§4-8), 실내40%(§4-9), 혼잡도(§4-10), 뷰포트 조회(§4-11).
  사용자 인증·즐겨찾기·기본출발지·최근검색은 **비대상**(프론트 전담, PLAN.md 확정).
  실내 회전·현재 위치 출발은 **미제공 확정**(§5-2·§5-3).
- 한 반복에서 **한 Phase의 한 작업 단위**만 진행하고 반드시 검증까지 돌린 뒤 커밋한다.
- 빨간불이면 다음으로 넘어가지 말고 그 지점을 고친다.

## Phase 0 — 검증 인프라 (블로커 선제거) ⚠️ 최우선
정본 문서가 "후속 과제"로 남긴, 루프의 초록불을 막는 3종을 먼저 채운다.

- [x] **ES 커스텀 이미지**: `elasticsearch:8.13.0` 기반 Dockerfile로 `analysis-nori`·`analysis-icu`
      플러그인 설치. (SEARCH.md §2 char_filter가 `icu_normalizer`+`nori_tokenizer` 의존 →
      순정 이미지면 `SearchIntegrationTest` 반드시 실패)
      → `docker/elasticsearch/Dockerfile`, 태그 `honggwart/elasticsearch-nori:8.13.0`
- [x] **docker-compose ES 서비스 추가**: 현재 untracked compose는 postgres만 존재 →
      위 커스텀 ES 이미지 서비스 추가(INFRASTRUCTURE.md §2 형태, 이미지만 커스텀으로 교체).
- [x] **Testcontainers ES 이미지**를 같은 커스텀 이미지로 지정.
      → `TestcontainersConfiguration`이 `docker/elasticsearch/Dockerfile`을 직접 빌드해 사용.
- [x] **`V2__seed.sql` 작성**: DATA_MODEL.md §4 시드 기준. 검색/라우팅 통합테스트가 전제하는
      최소 노드·간선·별칭·시설 데이터. **좌표 불일치 해소** — 실제 홍대 좌표(37.55…)로 통일.

## Phase 1 — Infrastructure  (참조: INFRASTRUCTURE.md)
- [x] build.gradle 의존성(JPA·data-elasticsearch·validation·postgresql·flyway·Testcontainers).
- [x] application.yml (datasource·jpa `ddl-auto: validate`·flyway·elasticsearch.uris).
- [x] V1 마이그레이션이 클래스패스에서 적용되는지 확인(이미 존재하는 `V1__init.sql` 사용).
- **검증**: INFRASTRUCTURE.md "부트스트랩 검증" 1~4 (bootRun + flyway_schema_history + ES health).

## Phase 2 — Data Model  (참조: DATA_MODEL.md)
- [x] Node/NodeAlias/Edge/Facility 엔티티·JPA 매핑(`parent_node_id` 자기참조, `edge.is_indoor`).
- [x] enum: `NodeType`(6종), `EdgeType`(5종), `RoutingMode`(routing/service에 배치 — ROUTING.md 파일표 기준).
- **소프트 결정(작게 확정하고 주석/문서에 근거 남김)**:
  - `facility.category`는 당분간 `VARCHAR(32)` 유지(§4-13 미결) — Java enum으로 굳히지 말 것.
  - `display_name`은 DATA_MODEL 규칙(`{parent.name} {room}호`)만 구현(§4-12 확장 미정).
- **검증**: 리포지토리 슬라이스 테스트 + V2 시드 로드.

## Phase 3 — Routing & Search  (DATA_MODEL 후 병행)
### Routing (참조: ROUTING.md)
- [x] 인메모리 그래프 로더, 모드별 가중치 배수(§2), 가상 노드 다중출발/다중도착 Dijkstra(§4),
      실외 회전만 생성하는 step 추출(§5), `RouteService`가 `routes[]` 반환(§6).
- **검증**: Dijkstra 단위 테스트 + `usedTarget`/실외 회전 규칙 테스트.
### Search (참조: SEARCH.md)
- [x] `SearchService` 인터페이스 + `ESSearchService`, `NodeDocument`, `TokenGenerator`,
      `NodeIndexer`(AFTER_COMMIT 동기 색인), ElasticsearchConfig(인덱스 settings/mappings).
- **검증**: `TokenGeneratorTest`, `SearchIntegrationTest`(Testcontainers ES), `IndexerTransactionTest`.

## Phase 4 — API  (참조: API.md)
- [x] 컨트롤러·HTTP DTO: `GET /api/search/autocomplete`, `GET /api/nodes/{id}`, `GET /api/route`.
- [x] `/api/admin/**` 쓰기 엔드포인트(보안 적용은 보류 항목이나 라우트는 마련).
- **검증**: 통합 테스트(수동 검증 curl 포함) → Definition of Done 전 항목 재확인.

## Progress Log (루프가 매 반복 갱신 — 다음 반복의 시작점)
> 각 항목은 **검증까지 초록불로 끝난** 작업 단위만 기록한다.

- **Iter 1 — Phase 0 / ES 커스텀 이미지 + compose 서비스** ✅
  - `docker/elasticsearch/Dockerfile` (nori + icu), compose `elasticsearch` 서비스 추가.
  - 검증: 이미지 빌드 성공 → `_cat/plugins`에 `analysis-icu`·`analysis-nori` 8.13.0 확인 →
    cluster health `green` → **SEARCH.md §2 settings 원문 그대로 인덱스 생성 성공**(플러그인 실증) →
    `place_index_analyzer("공학관 501호")` = `[공,공학,관,5,50,501,호]`,
    `place_search_analyzer("공학")` = `[공학]`(edge_ngram 미적용 확인) →
    prefix 검색 `공학`/`T`/`t50` 모두 히트(대소문자 무시 동작).
  - **다음 반복 시작점**: Phase 1 build.gradle 의존성 → 그 위에서 Phase 0 Testcontainers 이미지 지정.

- **Iter 2 — Phase 1 / 인프라 부트스트랩(의존성 + application.yml + V1 적용)** ✅
  - build.gradle: JPA·data-elasticsearch·validation·postgresql·flyway·Testcontainers(BOM 1.20.4).
  - application.yml: INFRASTRUCTURE.md §3 원문 그대로.
  - `gradlew` 실행권한 없어 `permission denied` → `chmod +x` 로 해결.
  - ⚠️ **빨간불 1건 만나서 고침 — Flyway가 아예 돌지 않았다.**
    기동은 성공했는데 `flyway_schema_history`도 테이블도 0개. 원인: **Spring Boot 4가 기술별
    자동설정을 개별 모듈로 분리**했고 `org.flywaydb:flyway-core`는 라이브러리만 줄 뿐
    자동설정을 끌고 오지 않는다. 엔티티가 아직 없어 `ddl-auto: validate`가 통과하는 바람에
    증상이 가려졌다. → `spring-boot-starter-flyway` 추가로 해결(근거는 build.gradle 주석).
    **교훈: "기동 성공"은 마이그레이션 성공의 증거가 아니다. 항상 DB를 직접 조회해 확인할 것.**
  - 검증(INFRASTRUCTURE.md "부트스트랩 검증" 1~4 전부):
    ① `docker-compose up -d` ② `bootRun` → `Started MapApplication`
    ③ `flyway_schema_history` → `1 | init | t`, 테이블 5개(node/edge/node_alias/facility/history)
    ④ ES health `green` / 추가로 `./gradlew test` BUILD SUCCESSFUL.
  - **다음 반복 시작점**: Phase 0 잔여 — Testcontainers를 커스텀 ES 이미지로 지정.
    현재 `MapApplicationTests`가 로컬 docker-compose DB에 붙고 있어(테스트가 외부 상태에 의존)
    Testcontainers 전환이 그 취약점도 함께 해소한다.

- **Iter 3 — Phase 0 / Testcontainers를 커스텀 ES 이미지로 지정** ✅
  - `TestcontainersConfiguration`(PG16 + 커스텀 ES, 둘 다 `@ServiceConnection`),
    `IntegrationTestSupport` 베이스, `ContainerEnvironmentTest`(검증 인프라 자체를 검증).
  - `MapApplicationTests`를 컨테이너 베이스로 전환 → 이제 `./gradlew test`가 로컬 compose 없이 돈다.
  - Dockerfile을 테스트가 직접 빌드하므로 `docker compose build` 선행이 불필요(CI 자립).
  - ⚠️ **빨간불 3건 연쇄. 특히 3번은 스펙 자체의 모순이라 판단이 필요했다.**
    1. `Could not find a valid Docker environment` — 처음엔 OrbStack 소켓 탐색 실패로 오진해
       `DOCKER_HOST` 주입을 넣었으나, DEBUG 로그를 켜보니 진짜 원인은
       **`client version 1.32 is too old. Minimum supported API version is 1.40`**.
       내가 임의로 고정한 Testcontainers `1.20.4` BOM이 원인이었다(번들 docker-java가 구버전 API로 협상,
       Docker 29.x가 거절). **핀을 제거하니 Spring Boot 4가 관리하는 2.0.5가 잡히며 해결.**
       오진으로 넣었던 `DOCKER_HOST` 우회는 원인이 아니었으므로 되돌렸다.
    2. Testcontainers 2.x는 모듈 좌표가 `org.testcontainers:testcontainers-*`로 바뀌었고
       `PostgreSQLContainer`가 `org.testcontainers.postgresql` 패키지로 이동 + self-type 제네릭 제거.
    3. ⚠️⚠️ **ES 8.13.0 → 9.2.8 (스펙 값 변경, 사용자 확인 필요)**.
       `[media_type_header_exception] Invalid media-type value on headers [Accept, Content-Type]`.
       Spring Boot 4.0.6 → spring-data-elasticsearch 6.0.5 → **elasticsearch-java 9.2.8**이 강제되고,
       9.x 클라이언트는 모든 요청에 `compatible-with=9` 헤더를 실어 8.13.0 서버가 전부 거절한다
       (cat API만이 아니라 색인·검색 포함 전 호출). 즉 **"Spring Boot 4.0.6"과 "ES 8.13.0"은
       공존 불가능하며 스펙이 내부적으로 모순**이다. Mission이 스택(Boot 4.0.6/Java 21)을 못박았으므로
       서버를 클라이언트와 동일한 9.2.8로 올렸다. `.claude/*`는 수정하지 않았다(참조 전용 규칙) —
       **INFRASTRUCTURE.md·SEARCH.md의 8.13.0 표기는 사용자가 9.2.8로 정정해야 한다.**
       기존 ES 볼륨에 8.13.0 데이터가 남아 `cannot upgrade ... directly to 9.2.8`로 기동 실패 →
       해당 볼륨 삭제(스모크 인덱스 외 데이터 없음).
  - 검증: **로컬 compose를 내린 상태에서** `./gradlew clean test` BUILD SUCCESSFUL (4 tests).
    ES 9.2.8에서 SEARCH.md §2 settings 재검증 → 인덱스 생성 성공,
    `place_index_analyzer("공학관 501호")` = `[공,공학,관,5,50,501,호]`로 **8.13.0과 토큰 동일**,
    prefix `공학`/`T`/`t50` 모두 히트 → **검색 설계는 버전 변경의 영향을 받지 않음**.
  - **다음 반복 시작점**: Phase 0 마지막 — `V2__seed.sql` 작성(DATA_MODEL.md §4).
    좌표는 계획대로 실제 홍대 좌표(37.55…)로 통일한다(API.md 예시와 일치).

- **Iter 4 — Phase 0 / `V2__seed.sql` (Phase 0 완료)** ✅
  - 노드 40 / 간선 45 / 별칭 10 / 시설 3, 건물 3(공학관·본관·학생회관), 출입구 7, 강의실 5.
  - 좌표는 실제 홍대(37.55…, 126.92…)로 통일 — API.md §2 응답 예시와 같은 체계.
  - **시드를 "행 채우기"가 아니라 검증 재료로 설계했다.** 가중치를 조정해 모드별 분기가
    실제로 발생하도록 만들었고, 그 주장을 독립 Dijkstra로 전부 확인했다(아래).
  - ⚠️ **층(floor) 모델링 결정 — Phase 3이 반드시 지켜야 함**:
    실외=0, 건물 1층 실내=1, **지상 ENTRANCE=1**로 둬서 DOOR 간선 양끝 floor를 일치시켰다
    (문만 지났는데 층이 바뀌는 가짜 전환 방지). 그래도 실외(0)↔출입구(1) 차이는 남으므로
    **`FLOOR_CHANGE`는 floor 변화만으로 만들면 안 되고 edge_type이 STAIR/ELEVATOR일 때로
    한정해야 한다.** ROUTING.md §5가 transport를 edge_type에서 도출하라고 하므로 이는
    문서와 어긋나는 게 아니라 문서가 이미 함의하는 바다. V2 파일 §0-2에 근거를 남겼다.
  - 검증 ①: `SeedDataTest`가 DATA_MODEL.md 검증 SQL을 테스트로 고정 —
    규모 카운트, **SYMBOLIC 무간선 불변식(0행)**, 공학관 ENTRANCE 3개·대표입구 1개,
    display_name 파생 규칙, 보행 노드 무명(無名), 교외 상점 degree=0, 시퀀스 setval.
  - 검증 ②: `flyway_schema_history`에 **V1·V2 모두 success=t** → DoD 6번 충족.
  - 검증 ③ **독립 Dijkstra로 설계 의도 실증**(WeightPolicy 표를 그대로 적용):
    · 103→101: SHORTEST/INDOOR=계단(61.2) vs **STAIR_AVOIDANCE=엘리베이터(58.0)** ✓
      동시에 SHORTEST와 INDOOR가 **완전히 같은 경로** → API.md "중복 병합 안 함" 검증 재료 ✓
    · 103→201: SHORTEST=실외(177, 실외간선 4) vs **INDOOR_PREFERRED=실내 연결통로(185, 실외 0)** ✓
    · 공학관→학생회관: SHORTEST는 **후문(12)**, INDOOR_PREFERRED는 **정문(11)** 선택
      → **모드별로 usedSource가 갈리는 케이스 확보**(ROUTING.md §6 설계 메모 / MultiEntranceTest) ✓
    · 공학관→본관: 전 모드가 3층 연결통로(13→23) 사용 → SYMBOLIC 양끝 입구 산출 검증 재료 ✓
    · 공학관→홍대돈까스(교외): **전 모드 NO ROUTE** → API.md §4 404 규칙 검증 재료 ✓
  - **다음 반복 시작점**: Phase 2 — Node/NodeAlias/Edge/Facility 엔티티·JPA 매핑.
    `ddl-auto: validate`가 V1 스키마와 엔티티를 대조하므로, 매핑이 틀리면 기동이 실패한다
    (= 이번엔 빨간불이 조용히 숨지 않는다).

- **Iter 5 — Phase 2 / 엔티티·리포지토리 매핑** ✅
  - 엔티티 4(Node·NodeAlias·Edge·Facility) + enum 3(NodeType·EdgeType·RoutingMode)
    + 리포지토리 4. `properties`는 전부 `@JdbcTypeCode(SqlTypes.JSON)`, 연관은 전부 LAZY 단방향,
    `@EqualsAndHashCode(of = "id")` (DATA_MODEL.md §3.2 그대로).
  - **필드명을 리포지토리 파생 쿼리에 맞춰 지었다**: `parentNode`/`fromNode`/`toNode`/`node`.
    이래야 문서가 지정한 `findAllByParentNodeId`·`findAllByFromNodeId`·`findByNodeId`가
    그대로 성립한다(필드를 `parent`로 지으면 `findAllByParentId`가 되어 문서와 어긋난다).
  - **소프트 결정 이행**: `Facility.category`는 `String`으로 뒀다. DATA_MODEL.md 파일표에
    `FacilityCategory.java`(enum)가 있으나 같은 문서 §2·§3이 "값 집합 미확정, VARCHAR(32) 유지"라고
    명시하고 계획도 "Java enum으로 굳히지 말 것"이라 했다. 지금 굳히면 미확정 값 집합이 코드에
    박혀 나중에 마이그레이션과 함께 뜯어내야 한다. `FacilityPersistenceTest`가 임의 값("PRINTER")을
    받는지로 이 결정을 고정한다.
  - **`WITH RECURSIVE` 자손 조회 추가**: ROUTING.md §4의 "자손 조회는 parent_node_id를 따라 재귀"를
    직계 자식 조회로 대충 때우지 않았다. 건물 → 층 → 출입구처럼 중간 계층이 끼면 직계만 봐서는
    출입구를 놓친다. 테스트도 그 구조로 검증한다.
  - ⚠️ **빨간불 2건**:
    1. `@DataJpaTest`·`@AutoConfigureTestDatabase` 심볼 해석 실패 — Spring Boot 4는
       **테스트 슬라이스도 기술별 모듈·패키지로 분리**했다. 의존성
       `spring-boot-starter-data-jpa-test` 추가 + 패키지 변경
       (`...boot.data.jpa.test.autoconfigure.DataJpaTest`,
        `...boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase`).
       → Iter 2의 Flyway 건과 같은 계열의 함정. **Boot 4에서는 "3.x에 있던 것"을 가정하지 말 것.**
    2. UNIQUE 위반 테스트가 `DataIntegrityViolationException` 대신 Hibernate 예외를 받음 —
       `EntityManager.flush()`를 직접 부르면 Spring의 예외 변환 경계를 지나지 않는다.
       리포지토리 `saveAndFlush`로 교체(실제 호출 경로와도 일치).
  - 검증: `./gradlew test` **29 tests BUILD SUCCESSFUL**.
    `@DataJpaTest`는 `replace = NONE`으로 **실제 PostgreSQL 컨테이너**를 쓴다 — 임베디드로
    갈아끼우면 JSONB도 `WITH RECURSIVE`도 검증되지 않아 슬라이스 테스트가 무의미해진다.
    `docker-compose up -d` + `bootRun` → `Started MapApplication`, JPA 리포지토리 4개 인식,
    **`ddl-auto: validate` 통과**(= 엔티티 매핑이 V1 스키마와 실제로 일치).
  - **다음 반복 시작점**: Phase 3 Routing — `WeightPolicy`·`Dijkstra`·`GraphRegistry`.
    Iter 4에서 시드로 검증한 기대 경로(103→101, 103→201, 공학관→학생회관/본관)를
    그대로 단위·통합 테스트의 기대값으로 쓴다.

- **Iter 6 — Phase 3 Routing (A) / 그래프 적재 + 가중치 + Dijkstra** ✅
  - `GraphNode`·`EdgeRef`·`GraphSnapshot`(불변) / `GraphLoader`·`GraphRegistry`(Spring)
    / `WeightPolicy`·`Dijkstra`(둘 다 Spring 비의존 — 순수 단위 테스트 가능).
  - **설계 판단 3건**:
    1. **가상 노드를 실제로 만들지 않았다.** ROUTING.md §4의 s*/t* 기법 대신 "모든 source를
       거리 0으로 큐에 seed + target 집합 최초 도달 시 종료"를 썼다. 0비용 간선은 거리를
       바꾸지 않으므로 **수학적으로 동일**하고, 음수 id sentinel을 인접 리스트에 끼워 넣지
       않아도 되며 §4의 "잘라내기" 단계 자체가 불필요해진다. 문서도 "sentinel"을 허용한다.
    2. **`edgePath`를 완화 시점에 기록한다.** 시드에 411↔414 STAIR/ELEVATOR 평행 간선이
       실제로 있어 노드열만으로는 통과 간선을 복원할 수 없다. StepExtractor의 실내/실외 판정과
       transport·road 산출이 전부 이 값에 의존하므로 여기서 놓치면 Phase 3(B)가 통째로 막힌다.
    3. **스냅샷 통째 교체**로 reload를 구현. 제자리 수정이면 재빌드 중인 탐색이 사라진 간선을
       밟는다. SYMBOLIC 배제는 리포지토리 조회와 `GraphSnapshot.of` **양쪽에서 이중 방어** —
       이 불변식이 깨지면 증상이 "경로가 좀 이상하다" 수준이라 원인 추적이 매우 어렵다.
  - ⚠️ 빨간불 1건(사소): Javadoc에 `s*/t*`를 적어 `*/`가 주석을 조기 종료 → 컴파일 실패. 문구 교체.
  - 검증: `./gradlew test` **66 tests BUILD SUCCESSFUL** (신규 27).
    · `WeightPolicyTest`: ROUTING.md §2 배수표 15칸 전부 + 모든 모드×EdgeType 커버리지.
    · `DijkstraTest`: 최단경로 순서·비용, edgePath 길이 불변식, **평행 간선 구분**,
      다중 출발/도착 최적 조합, 단방향, 미도달, 출발=도착, 모드별 경로 분기.
    · `GraphLoadingTest`: SYMBOLIC 미적재·관통 경로 부재·교외 상점 고립·양방향 등록·
      평행 간선 적재·properties 전달·reload·이중 방어.
    · **`SeedGraphRoutingTest` — Iter 4의 독립 Python Dijkstra 결과와 Java 구현이 전부 일치.**
      경로·비용을 구현에서 읽어 적은 것이 아니라 별도 오라클로 먼저 계산해 둔 값이라
      "구현을 되읊는 테스트"가 아니다. 61.2 / 58.0 / 177.0 / 185.0 / 94.0 / 67.0 모두 일치.
  - **다음 반복 시작점**: Phase 3 Routing (B) — `BearingCalculator` + `StepExtractor`.
    ⚠️ V2 §0-2 결정 준수 필수: **FLOOR_CHANGE는 floor 변화가 아니라 edge_type이
    STAIR/ELEVATOR일 때만** 생성한다(실외 0 ↔ 출입구 1 차이로 가짜 전환이 생기므로).

- **Iter 7 — Phase 3 Routing (B) / BearingCalculator + StepExtractor** ✅
  - `BearingCalculator`(구면 방위각·델타 정규화), `StepType`·`RouteStep`(+context/meta/landmark),
    `StepExtractor`(이벤트 추출 → 구간 분할 → 부가 필드).
  - **판단 4건**:
    1. **step이 경로를 빈틈없이 분할한다.** 각 step의 range는 자기 이벤트 지점 → 다음 이벤트
       지점이고 인접 step끼리 끝 인덱스를 공유한다. ROUTING.md 검증의 "직선 3노드 → step 2개"가
       성립하려면 DEPART가 도착 직전까지의 거리를 안아야 하기 때문이다. API.md §2 예시의
       DEPART `[0,0]`을 그대로 따르면 첫 구간 거리가 어느 step에도 안 들어가 합이 맞지 않는다.
       → 문서의 **계산 규칙**(§2 "구간 edge 거리 합")을 따르고 예시 표기는 따르지 않았다.
    2. **FLOOR_CHANGE를 수직 이동 간선으로 한정**(V2 §0-2 결정 이행). 테스트
       `enteringBuildingDoesNotFabricateFloorChange`가 실외 0 → 출입구 1에서 가짜 층 이동이
       없음을 고정한다.
    3. **연속 수직 이동을 하나로 묶었다.** 1→5층 계단이 간선 3개면 "2층까지/3층까지/5층까지"가
       줄줄이 나온다. 수단이 같을 때만 병합(계단→엘리베이터는 분리).
    4. **SYMBOLIC을 메타데이터로만 적재.** `context.buildingName`이 "가장 가까운 SYMBOLIC 조상"이라
       이름은 필요한데 통행은 불가해야 한다 → `GraphSnapshot`에 통행 맵과 메타데이터 맵을 분리.
       `contains()`는 여전히 false, 인접 리스트에도 여전히 없다.
  - ⚠️ **내가 만든 버그를 테스트에 박을 뻔했다**: `"%s로"`로 조사를 획일 처리해 **"계단로"**가
    생성됐는데, 처음엔 그 출력에 맞춰 단언을 썼다. 잘못된 출력을 정답으로 굳히는 것이므로
    코드를 고쳤다(받침 유무에 따라 "계단으로"/"엘리베이터로" 어구째 선택) + 조사 검증 테스트 추가.
  - 검증: `./gradlew test` **102 tests BUILD SUCCESSFUL** (신규 36).
    · `BearingCalculatorTest`: 동서남북 ±1°, 델타 정규화, **북쪽 가로지르기(350°→10°)**,
      위도 보정(37.55에서 45°가 아니라 ~38°).
    · `StepExtractorTest`: ROUTING.md 검증 항목 전부 — 직선 2 step / 실외 좌·우회전 /
      **실내 회전 억제** / **경계 회전 억제(ENTER만)** / 엘리베이터 FLOOR_CHANGE /
      완만한 곡선 흡수 / ENTER·EXIT 각 1개 / **옥외 계단 오분류 방지** /
      `polyline[i].indoor` 규칙 + 마지막 점 복사 / context·road·landmark / 거리 합 일치.
    · `SeedStepExtractionTest`: **시드 실좌표가 설계 의도대로 회전을 만드는지** 확인 —
      103→201에서 `DEPART, EXIT_BUILDING, TURN_RIGHT(305), ENTER_BUILDING, ARRIVE`,
      곡선 구간 회전 0개, step 거리 합 = 177m.
  - **다음 반복 시작점**: Phase 3 Routing (C) — `RouteService`가 `routes[]` 반환(ROUTING.md §6).
    summary(bound·features·floorChanges), from/to(usedNodeId·entranceName·multiEntrance),
    polyline 조립. **모드별 후보를 병합하지 말 것**(동일 경로도 별도 원소).

- **Iter 8 — Phase 3 Routing (C) / RouteService — Routing 완료** ✅
  - `RouteResult`(+Summary·Bound·Features·Endpoint·PolylinePoint), `RouteService`,
    `NodeNotFoundException`.
  - **판단 3건**:
    1. **반환 순서를 요청 집합과 분리했다.** `Set<RoutingMode>`는 순서가 없으므로 요청 순서를
       따르면 순서가 비결정적이 된다. `RoutingMode.values()`를 돌며 필터링해
       **항상 선언 순서**를 보장한다(API.md §2 "순서 고정" = Figma chip 배치 순서).
    2. **`floorChanges`는 간선 수가 아니라 안내 횟수**(FLOOR_CHANGE step 수). 1층→5층 계단은
       간선 3개지만 사용자에겐 "한 번의 층 이동"이다. 반면 `features.stairs`는 **간선 통과 수**라
       3이다 — 둘의 의미가 다르므로 테스트로 함께 못박았다(stairs=3 ∧ floorChanges=1).
    3. **`summary.distanceMeters`는 raw weight 합**(모드 배수 미적용). 실외 경로의 탐색 비용은
       배수 때문에 553이지만 사용자에게 보이는 거리는 177이어야 한다.
  - **폴백 분기를 위해서만 임시 데이터를 만들었다**(`EntranceFallbackTest`). 시드의 건물은 모두
    출입구가 있어 ROUTING.md §4의 "ENTRANCE 자손이 없을 때" 분기가 실행되지 않기 때문이다.
    ⚠️ **롤백에 기대지 않고 명시적으로 정리했다** — `@Transactional` 롤백은 DB만 되돌리고
    `GraphRegistry` 스냅샷에는 유령 노드가 남아 같은 컨텍스트의 다른 테스트를 오염시킨다.
    인메모리 캐시는 트랜잭션을 따라 되돌아가지 않는다.
  - 검증: `./gradlew test` **125 tests BUILD SUCCESSFUL** (신규 23). 빨간불 없음.
    · RouteIntegration: polyline 9점·좌표/층/indoor, raw 거리(177/185), duration, bound 포함관계,
      features(stairs 3 vs elevators 1), floorChanges=1, step 거리 합 = summary, DEPART~ARRIVE.
    · MultiRoute: 후보 3개 선언 순서, **요청 순서 무관**, **동일 경로 병합 안 함**,
      모드별 summary 차이(177/185/177), 전 모드 실패 시 빈 목록, 미존재 노드 예외.
    · MultiEntrance: 최단 입구 선택(후문), multiEntrance 플래그, **모드별 usedNodeId 분기**
      (SHORTEST=후문 / INDOOR=정문), SYMBOLIC↔SYMBOLIC 양끝 입구 치환(13↔23), 비SYMBOLIC 처리.
  - **다음 반복 시작점**: Phase 3 Search — `TokenGenerator` 먼저(SEARCH.md §3, DB·ES 불필요한
    순수 단위). 그다음 `NodeDocument`·`ElasticsearchConfig`(§2 settings)·`ESSearchService`(§5)·
    `NodeIndexer`(§4 AFTER_COMMIT).

- **Iter 9 — Phase 3 Search (A) / TokenGenerator** ✅
  - `TokenGenerator.generate(node, aliases, parentNode, parentAliases)` — SEARCH.md §3 분기 규칙
    (SYMBOLIC=자기 별칭만 / room_number 보유=건물별칭×호실 전개 / 그 외=고유명+자기 별칭).
  - **판단 3건**:
    1. **공백 유무 두 변형을 모두 생성**('T 501'·'T501'). §2의 `squeeze_space`는 다중 공백을
       줄일 뿐 제거하지 않으므로 두 표기의 등가는 분석기가 아니라 토큰 펼침의 책임이다.
    2. **대소문자를 낮추지 않는다.** §2의 `lowercase` 필터가 색인·질의 양쪽에 동일하게 걸리므로
       여기서 낮추면 원본 표기만 잃는다. 테스트로 `T501` 유지 / `t501` 미생성을 고정.
    3. **부모의 정규명도 건물 표기에 포함**. 별칭 테이블에 정규명이 없는 건물이 있으면
       '공학관 501호'라는 가장 기본 표기가 통째로 빠진다.
  - **검색 제외를 3중으로 막았다**: 리포지토리 조건(§2) + 색인 경로(§4·§6, 다음 반복) 외에
    `generate()`가 `searchable=false`면 빈 목록을 반환한다. 곡선용 WAYPOINT가 자동완성에
    새어 나오면 증상만 보고 원인을 찾기 어렵기 때문.
  - ⚠️ 한계 기록: §3은 "호실 단독(가중치 ↓)"을 요구하나 1차 도큐먼트는 노드 단위 `weight`
    하나뿐이라 **토큰별 가중치를 표현하지 못한다.** 같은 목록에 넣고 주석으로 남겼다.
  - 검증: `./gradlew test` **143 tests BUILD SUCCESSFUL** (신규 18). 빨간불 없음.
    · `TokenGeneratorTest`: §3 표의 전 패턴, SYMBOLIC 호실 토큰 없음, **searchable=false 제외**,
      편의시설 분기, 부모 없는 강의실, 중복 없음, 공백 정리, 대소문자 보존.
    · `SeedTokenGenerationTest`: **시드 실데이터로 SEARCH.md §2 예시 토큰 재현** —
      `공학관 501호`·`T동 501호`·`T501`·`전자공학과 사무실` 전부 생성.
      DoD의 `q=공학`이 닿도록 `공학 501호`·`공학501`도 확인.
      시드의 **모든** searchable 노드가 토큰≥1, **모든** 비searchable 노드가 토큰 0.
  - **다음 반복 시작점**: Search (B) — `NodeDocument`·`ElasticsearchConfig`(§2 settings/mappings를
    코드로) + `ESSearchService.autocomplete`(§5). Iter 1·3에서 curl로 검증한 그 settings를
    그대로 코드에 옮기면 된다.

- **Iter 10 — Phase 3 Search (B) / 인덱스 + 도큐먼트 + 자동완성 + 전체 재색인** ✅
  - `es/nodes-settings.json`·`es/nodes-mappings.json`(§2 원문), `NodeDocument`,
    `NodeSearchRepository`, `ElasticsearchConfig`(기동 시 인덱스 생성),
    `SearchService`/`ESSearchService`(§5), `NodeIndexer.reindexAll()`(§6), DTO 2종.
  - **판단 4건**:
    1. **settings/mappings를 JSON 리소스로 두고 애너테이션으로 참조.** 같은 설정을 문서와 코드에
       두 번 적지 않기 위함이며, Iter 1·3에서 curl로 검증한 JSON을 그대로 옮겼다.
    2. **`createIndex = false` + 기동 시 명시적 생성.** 리포지토리 자동 생성에 맡기면 인덱스가
       언제 생기는지 불명확하고 실패가 조용히 넘어간다. 설정 없이 색인이 시작되면 ES가 동적
       매핑을 만들어 `ngram_tokens`가 평범한 text가 되고 **오류 없이 prefix 검색만 망가진다.**
    3. **질의에 edge_ngram을 적용하지 않는다**(§2 "edge_ngram은 색인 전용"). `ngram_tokens`에
       평범한 `match`를 쓰는 것이 곧 prefix 매칭이다. + `tokens` 완전 일치에 boost 3.0.
    4. **노드당 도큐먼트 1개**라 §5의 "node_id distinct"는 구조적으로 보장되지만, 색인이 깨진
       경우에도 한 줄이 유지되도록 Java에서 한 번 더 접었다.
  - ⚠️ 빨간불 1건: 인덱스 settings 단언이 실패 — settings가 `index` 아래 **중첩**되어 오는데
    최상위 키를 훑었다. 구조를 확인하고 문자열 전체 대조로 수정.
  - 검증: `./gradlew test` **156 tests BUILD SUCCESSFUL** (신규 13).
    · **DoD 3 선행 확인**: `autocomplete("공학")` → 공학관·공학관 501호 모두 반환.
    · 표기 변형 `T501`/`T동 501`/`공학관 501`/`501호`가 **모두 같은 노드**로 귀결.
    · 대소문자 무시(`t501`), 같은 nodeId 중복 없음, limit 준수, 빈 질의 빈 목록.
    · **WAYPOINT·JUNCTION이 색인에 없음**(301·302·401·411 부재로 확인).
    · category는 편의시설에만(CAFE), 일반 노드는 null.
    · `findById`가 RDB에서 parent·entrances(대표 입구 1개)·facility(onCampus=false)까지 반환.
    · **인덱스가 동적 매핑이 아님을 settings 문자열로 직접 확인**(nori_tokenizer·icu_normalizer·
      edge_ngram·place_* 분석기 존재) → Phase 0 커스텀 이미지가 실제로 값을 하는 지점.
    · 재색인 멱등성.
  - **다음 반복 시작점**: Search (C) — `NodePersistedEvent`/`NodeDeletedEvent` +
    `@TransactionalEventListener(AFTER_COMMIT)` 동기 색인, `IndexerTransactionTest`
    (롤백 시 미색인 / 커밋 시 즉시 검색 가능).

- **Iter 11 — Phase 3 Search (C) / 트랜잭션 동기화 트리거 — Search 완료** ✅
  - `NodePersistedEvent`·`NodeDeletedEvent`·`GraphChangedEvent`,
    `NodeIndexer`에 AFTER_COMMIT 리스너, `GraphRegistry`에 reload 리스너,
    `NodeCommandService`(쓰기 진입점 + 이벤트 발행 — Phase 4 AdminController가 이것을 호출).
  - **판단 4건**:
    1. **AFTER_COMMIT** — 커밋 전에 색인하면 롤백 시 ES에만 남는 유령 문서가 생긴다.
       **ES도 GraphRegistry도 트랜잭션을 따라 롤백되지 않는다**는 것이 이 설계의 근거다.
    2. **리스너에 `REQUIRES_NEW`** — 이 시점의 원래 트랜잭션은 이미 커밋돼 재사용할 수 없어,
       새 트랜잭션 없이는 노드·별칭 조회가 실패한다.
    3. **색인 후 명시적 refresh** — ES 기본 refresh 주기가 1초라 없으면 "저장했는데 안 나오는"
       구간이 생긴다. §4의 동기 색인 취지와 "커밋 → 즉시 검색 가능" 검증을 만족시키려면 필요.
       비용은 관리자 편집 빈도상 감당 가능하고, 대량 변경은 `reindexAll`이 한 번만 refresh한다.
    4. **이벤트 발행을 한곳(`NodeCommandService`)에 모았다.** 리포지토리를 직접 쓰면 색인·그래프가
       조용히 어긋난다. 변경 종류별 발행 대상도 구분(별칭·시설=색인만, 간선=그래프만, 노드=둘 다).
  - ⚠️ **빨간불 1건이 실제 품질 문제를 드러냄**: 별칭 테스트의 사전 조건이 깨졌는데, 원인은
    `'임시별칭'`과 `'임시색인검증노드'`가 `임시` 토큰을 공유해 매칭된 것.
    테스트 문구만 고치지 않고 **질의를 `operator=AND`로 조였다** — 기본 OR이면 질의 토큰 중
    하나만 걸려도 히트라 자동완성에 무관한 후보가 섞인다. §5가 제안한 `bool_prefix`도
    "마지막 항만 prefix, 나머지는 모두 일치"라 AND 쪽에 가깝다.
    기존 검색 케이스(공학·T·T501·t501·501호·공학관 501)는 전부 그대로 통과.
  - 검증: `./gradlew test` **163 tests BUILD SUCCESSFUL** (신규 7).
    · `IndexerTransactionTest`: **롤백 → 미색인 + DB에도 없음**, **커밋 → 즉시 검색 가능**,
      삭제 → 색인에서 제거, **searchable true→false → 삭제로 처리**(§4),
      별칭 추가 → 그 별칭으로 검색, **커밋 후 그래프 자동 reload**, **롤백 시 그래프 불변**.
  - **다음 반복 시작점**: Phase 4 API — `SearchController`(`/api/search/autocomplete`,
    `/api/nodes/{id}`), `RouteController`(`/api/route`), `ApiExceptionHandler`.
    **DoD 3·4·5가 여기서 초록불이 된다.**

- **Iter 12 — Phase 4 API (A) / 사용자 대상 컨트롤러 — DoD 3·4·5 달성** ✅
  - `SearchController`·`RouteController`·`ApiExceptionHandler`·`ErrorResponse`,
    `RouteResponse` HTTP DTO 일습, `InvalidParameterException`·`RouteNotFoundException`.
  - **판단 3건**:
    1. **HTTP DTO를 도메인과 분리.** JSON 계약이 도메인 모델과 형태가 다르다 —
       `polylineRange`는 객체가 아니라 **배열** `[start,end]`이고, `meta`는 FLOOR_CHANGE에만
       나타나야 한다(`@JsonInclude(NON_NULL)`). 반면 `road`·`landmark`는 계약상 null로 노출된다.
    2. **쿼리 파라미터는 컨트롤러에서 직접 검증**하고 `InvalidParameterException`으로 통일했다.
       Bean Validation은 본문이 있는 요청(관리자 API)에 적용한다 — 쿼리 파라미터 검증 예외는
       프레임워크 버전마다 타입이 달라 오류 응답 형태가 흔들린다.
    3. **모든 4xx·5xx를 `{error:{code,message}}` 한 형태로** 모았다. 마지막 방어선은 예외
       메시지를 그대로 내보내지 않는다(내부 구조 노출 방지) — 원인은 로그로만.
  - ⚠️ **DoD를 막을 뻔한 구멍을 발견해 메웠다**: 시드는 Flyway가 DB에 직접 넣으므로 색인
    이벤트가 발생하지 않는다. 새 ES 볼륨으로 기동하면 **오류 없이 검색 결과만 비는** 상태가 된다.
    `ElasticsearchConfig`가 기동 시 색인이 비어 있으면 DB로부터 복구하도록 했다(ES는 파생
    저장소이므로 원천에서 언제든 복원 가능해야 한다). 비어 있을 때만 돌아 재기동 비용은 없다.
  - ℹ️ **`q=공학`은 퍼센트 인코딩이 필요하다.** 인코딩하지 않은 비ASCII 질의는 **Tomcat이
    HTTP 파서 단계에서 400으로 거절**하며 애플리케이션에 도달조차 하지 않는다(로그 0건 확인).
    RFC 3986상 정상 동작이고 브라우저·fetch·axios는 모두 자동 인코딩한다.
    curl로 확인할 때만 `--data-urlencode` 또는 `%EA%B3%B5%ED%95%99`을 쓰면 된다.
  - 검증: `./gradlew test` **184 tests BUILD SUCCESSFUL** (신규 21, `ApiContractTest`).
    **실제 기동 + curl로 DoD 직접 확인**(`docker-compose down -v`로 볼륨까지 지운 뒤):
    · DoD 1 `bootRun` → `Started MapApplication`, 그래프 37노드/45간선, 색인 12건 자동 복구
    · DoD 2 `./gradlew test` 전체 통과
    · DoD 3 `/api/search/autocomplete?q=공학` → 공학관·501호·401호·101호 4건
    · DoD 4 `/api/route?fromNodeId=103&toNodeId=101` → routes 3개, 모드별 거리 58/58/62
    · DoD 5 `/api/nodes/101` → parent·floor·roomNumber 포함 상세
    · DoD 6 `flyway_schema_history` V1·V2 모두 `success=t`
  - **다음 반복 시작점**: Phase 4 (B) — `/api/admin/**` 라우트.
    `NodeCommandService`가 이미 쓰기·이벤트 발행을 담당하므로 컨트롤러는 얇다.
    **이 항목이 남아 있어 아직 완료 선언하지 않는다.**

- **Iter 13 — Phase 4 API (B) / `/api/admin/**` — 계획 전 항목 완료** ✅
  - `AdminController`(Node·NodeAlias·Edge·Facility CRUD + graph/reload + index/reindex),
    `AdminRequests`(Bean Validation), `NodeCommandService`에 생성·수정 오버로드 추가.
  - **판단 3건**:
    1. **컨트롤러를 얇게 유지**하고 쓰기·이벤트 발행은 전부 `NodeCommandService`에 맡겼다.
       리포지토리를 직접 부르면 색인·그래프가 갱신되지 않아 DB와 조용히 어긋난다.
    2. **PUT은 전체 교체 의미**로 명시했다. 부분 수정을 흉내 내면 "보내지 않은 값이 남아 있는지"가
       호출자마다 다르게 해석된다.
    3. **출입구 전용 엔드포인트를 만들지 않았다**(API.md §3 그대로) —
       `nodeType=ENTRANCE` + `parentNodeId`인 일반 노드 생성이 곧 출입구다.
       테스트가 생성 직후 부모의 `entrances`에 4번째로 나타나는지로 이를 확인한다.
  - ⚠️ **빨간불 2건**:
    1. 테스트 헬퍼 `post(String, Object)`가 정적 임포트한 `MockMvcRequestBuilders.post`를
       가려 컴파일 실패 → `createAndGetId`로 개명.
    2. **`ObjectMapper` 빈이 없다** — Spring Boot 4는 **Jackson 3**을 쓰며 패키지가
       `tools.jackson.databind`로 바뀌었다(`com.fasterxml.jackson.databind` 아님).
       Iter 2·5와 같은 계열의 함정. 애너테이션은 여전히 `com.fasterxml.jackson.annotation`이라
       `@JsonInclude`는 그대로 동작한다(ApiContractTest가 실증).
  - 검증: `./gradlew clean test` **196 tests BUILD SUCCESSFUL** (신규 12).
    · `AdminApiTest`: 201+Location, ENTRANCE 자식이 부모 entrances에 반영, 노드 수정 반영,
      Facility CRUD, 별칭 추가·삭제가 검색에 반영, 필수 필드 누락 400, 미존재 부모 404,
      **간선 추가 후 수동 reload 없이 라우팅 가능**(GraphChangedEvent), reload/reindex 응답,
      **삭제가 검색·상세에 함께 전파**.
    · 테스트가 시드를 건드리므로 **명시적 정리**(롤백은 ES·그래프를 되돌리지 못한다).

## 최종 상태 — Definition of Done 전 항목 초록불 (Iter 13, 볼륨 초기화 후 실측)
1. ✅ `docker-compose up -d` → `./gradlew bootRun` → `Started MapApplication` (에러 없음)
2. ✅ `./gradlew clean test` → **196 tests, 0 failures** (Testcontainers 포함)
3. ✅ `GET /api/search/autocomplete?q=공학` → 4건(공학관·501호·401호·101호)
4. ✅ `GET /api/route?fromNodeId=1&toNodeId=3` → `routes[]` 3개
   (SHORTEST 94m/후문 · INDOOR_PREFERRED 184m/정문 · STAIR_AVOIDANCE 94m/후문 —
    모드별로 사용 입구가 갈리는 것까지 실제 응답에서 확인)
5. ✅ `GET /api/nodes/1` → 공학관 상세, entrances 3개
6. ✅ `flyway_schema_history` → V1·V2 모두 `success=t`

### 인계 사항 (사용자 확인 필요)
- ⚠️ **`.claude/INFRASTRUCTURE.md`·`SEARCH.md`의 "Elasticsearch 8.13.0" 표기를 9.2.8로 정정 필요.**
  Spring Boot 4.0.6은 elasticsearch-java 9.2.8을 강제하고 9.x 클라이언트는 8.x 서버와 통신할 수
  없다(모든 요청이 `media_type_header_exception`). 문서 두 곳이 서로 모순이라 서버를 올렸다.
  참조 전용 규칙에 따라 `.claude/*`는 수정하지 않았다. (Iter 3)
- ℹ️ `q=공학`은 퍼센트 인코딩 필요. 미인코딩 비ASCII는 **Tomcat이** 400으로 거절하며 앱에
  도달하지 않는다(RFC 3986 정상 동작, 브라우저는 자동 인코딩). curl은 `--data-urlencode` 사용.
- ⚠️ `/api/admin/**`는 **인증 없음** — 1차 프로토타입 한정(API.md §3 명시). 운영 전 필수.
- 미구현(계획상 범위 밖): SPEC_ALIGNMENT.md §4 미결 항목 전부, 토큰별 가중치(§3 "호실 단독 ↓").

## 참조 문서
- 인덱스: `.claude/PLAN.md` · 청사진: `.claude/ARCHITECTURE.md`
- 영역별: INFRASTRUCTURE / DATA_MODEL / ROUTING / SEARCH / API `.md`
- 범위·추적: `.claude/SPEC_ALIGNMENT.md` (§4 미결 = 구현 금지 목록)
