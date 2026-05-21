# PLAN.md — 교내 시설 길찾기 시스템 (인덱스)

## Context

[DRAFT.md](../DRAFT.md) 설계 초안을 사용자 결정에 맞춰 확정한 Spring Boot 백엔드의 구현 인덱스. 핵심 변경점은 다음과 같다.

- **장소 모델**: `Place.entranceNodeId`(1:1) → `PlaceEntrance` 조인 테이블(1:N). 한 장소가 정문/후문/연결통로 등 여러 출입 노드를 가진다.
- **Building 통합**: 별도 Building 테이블 폐기. `Place.kind = BUILDING | ROOM | FACILITY`로 통합, `parent_place_id`로 강의실↔건물 표현. 별칭은 `PlaceAlias`.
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
| [DATA_MODEL.md](DATA_MODEL.md) | Place/PlaceAlias/PlaceEntrance/Node/Edge 스키마·JPA 매핑·시드 데이터 |
| [ROUTING.md](ROUTING.md) | 인메모리 그래프·Dijkstra·가중치 모드·실내 회전 무시 step 추출 |
| [SEARCH.md](SEARCH.md) | Elasticsearch 색인·토큰 생성 규칙·트랜잭션 커밋 후 동기 색인 |
| [API.md](API.md) | 검색·라우팅·관리자 REST API 계약 및 컨트롤러 |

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

- 사용자 인증(Spring Security + JWT) — 운영 전 필수.
- 초성 검색(`ㄱㅎㄱ` → `공학관`).
- 다국어(영문 명칭).
- 오타 보정(fuzzy), 형태소 분석 — ES analyzer 확장 검토.
- 곡선이 급한 경우의 슬라이딩 윈도우 회전 감지([../DRAFT.md](../DRAFT.md) §5.5 개선안).
- 관리자 GUI(편집 화면, 지도 위 노드 찍기).
- 가중치 정책 튜닝(실데이터 기반).
- 실시간 위치/재탐색(현 설계 범위 밖, 변경 없음).
