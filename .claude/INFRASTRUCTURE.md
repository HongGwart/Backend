# INFRASTRUCTURE.md — 인프라·환경 부트스트랩

## 목표 (Goal)

Spring Boot 애플리케이션이 PostgreSQL과 Elasticsearch에 정상 연결되어 기동되도록 의존성·설정·로컬 개발 환경·Flyway 초기 마이그레이션을 구성한다. 이후의 모든 작업 단위가 이 환경 위에서 진행된다.

## 선행조건 (Prerequisites)

없음. 이 영역이 가장 첫 작업이다.

전제: 사용자 머신에 Docker(또는 Docker Desktop)가 설치되어 있어야 한다.

## 변경/생성 파일 (Files to Change)

| 경로 | 종류 | 역할 |
|------|------|------|
| [../build.gradle](../build.gradle) | 수정 | JPA·ES·PostgreSQL·Flyway·Testcontainers 의존성 추가 |
| [../src/main/resources/application.yml](../src/main/resources/application.yml) | 수정 | datasource, JPA, Elasticsearch URI, Flyway 설정 |
| `../docker-compose.yml` | 신규 | 로컬 PostgreSQL + Elasticsearch 컨테이너 |
| `../src/main/resources/db/migration/V1__init.sql` | 신규 | 도메인 스키마 (실제 DDL은 [DATA_MODEL.md](DATA_MODEL.md)에서 정의된 것을 그대로 사용) |

## 구현 (Implementation)

### 1. build.gradle 의존성 추가

기존 [../build.gradle](../build.gradle)의 `dependencies` 블록에 다음을 추가한다.

```gradle
implementation 'org.springframework.boot:spring-boot-starter-data-jpa'
implementation 'org.springframework.boot:spring-boot-starter-data-elasticsearch'
implementation 'org.springframework.boot:spring-boot-starter-validation'
implementation 'org.postgresql:postgresql'
implementation 'org.flywaydb:flyway-core'
implementation 'org.flywaydb:flyway-database-postgresql'
testImplementation 'org.testcontainers:postgresql'
testImplementation 'org.testcontainers:elasticsearch'
testImplementation 'org.testcontainers:junit-jupiter'
```

Spring Boot 4.0.6 / Java 21 설정(`toolchain`)은 유지한다.

### 2. docker-compose.yml 신규 작성

프로젝트 `Backend/` 디렉터리에 다음 내용으로 생성한다.

```yaml
services:
  postgres:
    image: postgres:16
    environment:
      POSTGRES_DB: honggwart
      POSTGRES_USER: honggwart
      POSTGRES_PASSWORD: honggwart
    ports: ["5432:5432"]
  elasticsearch:
    image: docker.elastic.co/elasticsearch/elasticsearch:8.13.0
    environment:
      discovery.type: single-node
      xpack.security.enabled: "false"
    ports: ["9200:9200"]
```

### 3. application.yml 갱신

기존 application.yml(`spring.application.name: map`만 있음)에 다음 섹션을 추가한다.

```yaml
spring:
  application:
    name: map
  datasource:
    url: jdbc:postgresql://localhost:5432/honggwart
    username: honggwart
    password: honggwart
    driver-class-name: org.postgresql.Driver
  jpa:
    hibernate:
      ddl-auto: validate          # Flyway가 DDL을 관리, JPA는 검증만
    properties:
      hibernate.format_sql: true
  flyway:
    enabled: true
    locations: classpath:db/migration
    baseline-on-migrate: false
  elasticsearch:
    uris: http://localhost:9200
```

### 4. Flyway V1__init.sql

[DATA_MODEL.md](DATA_MODEL.md)의 §1 (Place/PlaceAlias/PlaceEntrance)과 §2 (Node/Edge) 스키마를 그대로 옮긴다.

**참고**: DDL 정의의 단일 출처는 [DATA_MODEL.md](DATA_MODEL.md)이다. 이 파일은 V1 SQL이 그곳의 DDL을 복사해서 사용한다는 사실만 명시한다(DDL 자체를 두 곳에 중복 정의하지 않는다).

테이블 간 참조 순서 때문에 다음 순서로 작성해야 한다.

1. `place` (parent_place_id self-FK 포함)
2. `node` (place_id → place.id FK 포함)
3. `edge` (from/to_node_id → node.id FK)
4. `place_alias` (place_id → place.id FK)
5. `place_entrance` (place_id → place.id, node_id → node.id FK)

## 검증 (Verification)

### 부트스트랩 검증
1. `docker-compose up -d`로 PostgreSQL + Elasticsearch 기동.
2. `./gradlew bootRun`이 에러 없이 실행되어야 한다.
3. 다음 SQL로 Flyway 적용 확인:
   ```sql
   SELECT version, description, success
   FROM flyway_schema_history
   ORDER BY installed_rank DESC;
   ```
   `V1__init.sql`이 `success=true`로 기록되어 있어야 한다.
4. ES `curl http://localhost:9200/_cluster/health`가 `status: green` 또는 `yellow`(단일 노드).

### 환경 청소
- `docker-compose down -v`로 컨테이너·볼륨 모두 제거 → 재기동 시 빈 DB에서 V1이 다시 적용되는지 확인.

## 참조 (References)

- 스키마 정의 원본: [DATA_MODEL.md](DATA_MODEL.md)
- 시스템 청사진: [ARCHITECTURE.md](ARCHITECTURE.md)
- 설계 초안: [../DRAFT.md](../DRAFT.md)
