-- V1__init.sql — 도메인 초기 스키마
-- 정의 원본(단일 출처): .claude/DATA_MODEL.md §1·§2
-- FK 참조 순서: node → edge → node_alias → facility

-- Node: 검색·길찾기의 단일 단위. 그래프의 점이자 사용자가 검색하는 대상
CREATE TABLE node (
  id             BIGSERIAL PRIMARY KEY,
  name           VARCHAR(200) NULL,                 -- 검색 대상 노드의 정규명. WAYPOINT/JUNCTION은 NULL
  display_name   VARCHAR(200) NULL,                 -- "공학관 501호" 등 파생 표시명
  lat            DOUBLE PRECISION NOT NULL,
  lng            DOUBLE PRECISION NOT NULL,
  floor          INTEGER NOT NULL DEFAULT 0,        -- 실외=0
  parent_node_id BIGINT NULL REFERENCES node(id),   -- 상징 노드 포함 관계 (T동 ⊃ 정문·T501…)
  node_type      VARCHAR(20) NOT NULL,              -- WAYPOINT|JUNCTION|ENTRANCE|VERTICAL_LINK|POI|SYMBOLIC
  searchable     BOOLEAN NOT NULL DEFAULT false,    -- ES 색인 대상 여부
  room_number    VARCHAR(20) NULL,                  -- "501"
  properties     JSONB NOT NULL DEFAULT '{}',       -- isPrimary/landmark/accessibility 등
  created_at     TIMESTAMP NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_node_parent ON node(parent_node_id);
CREATE INDEX idx_node_floor  ON node(floor);
CREATE INDEX idx_node_searchable ON node(searchable) WHERE searchable;

CREATE TABLE edge (
  id            BIGSERIAL PRIMARY KEY,
  from_node_id  BIGINT NOT NULL REFERENCES node(id),
  to_node_id    BIGINT NOT NULL REFERENCES node(id),
  weight        DOUBLE PRECISION NOT NULL,          -- 미터 기반
  edge_type     VARCHAR(20) NOT NULL,               -- CORRIDOR|OUTDOOR_PATH|STAIR|ELEVATOR|DOOR
  is_indoor     BOOLEAN NOT NULL,                   -- 이 구간이 실내인지. 실내/실외 판정의 단일 진실 원천
  bidirectional BOOLEAN NOT NULL DEFAULT true,
  properties    JSONB NOT NULL DEFAULT '{}'         -- roadName/corridorName/crosswalk 등
);
CREATE INDEX idx_edge_from ON edge(from_node_id);
CREATE INDEX idx_edge_to   ON edge(to_node_id);

-- NodeAlias: 상징 노드 별칭(T동, 공학관, T)과 개별 노드 별칭(전자공학과 사무실 등)을 모두 수용
CREATE TABLE node_alias (
  id      BIGSERIAL PRIMARY KEY,
  node_id BIGINT NOT NULL REFERENCES node(id) ON DELETE CASCADE,
  alias   VARCHAR(200) NOT NULL,
  UNIQUE(node_id, alias)
);
CREATE INDEX idx_node_alias_node ON node_alias(node_id);

-- Facility: 편의시설·교외 상점. 이름·좌표·검색은 node가 갖고 여기엔 속성만 둔다
CREATE TABLE facility (
  id         BIGSERIAL PRIMARY KEY,
  node_id    BIGINT NOT NULL REFERENCES node(id) ON DELETE CASCADE,
  category   VARCHAR(32) NOT NULL,
  on_campus  BOOLEAN NOT NULL DEFAULT true,         -- false = 주변상권(교외 상점)
  properties JSONB NOT NULL DEFAULT '{}',           -- 운영시간·이미지·주소 등
  created_at TIMESTAMP NOT NULL DEFAULT now(),
  updated_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_facility_node     ON facility(node_id);
CREATE INDEX idx_facility_category ON facility(category);
