-- V2__seed.sql — 초기 시드 데이터
-- 정의 원본(단일 출처): .claude/DATA_MODEL.md §4
--
-- 목적: 검색·라우팅 통합 테스트가 전제하는 최소 캠퍼스 그래프를 만든다.
-- 단순히 "행을 채운다"가 아니라, ROUTING.md·SEARCH.md의 검증 항목이 실제로 갈라지도록
-- 설계했다. 어떤 구조가 어떤 테스트를 위한 것인지는 아래 §0에 정리한다.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- §0. 이 시드가 의도적으로 보장하는 성질
-- ─────────────────────────────────────────────────────────────────────────────
-- (1) SYMBOLIC 노드(1·2·3)에는 간선이 하나도 붙지 않는다.
--     붙이면 정문 → 공학관 → 후문 같은 0비용 관통 경로가 생긴다(DATA_MODEL.md §1 불변식).
--
-- (2) 모드별로 서로 다른 경로가 실제로 나온다 — 가중치를 그렇게 맞췄다.
--     · STAIR_AVOIDANCE: 공학관 1층→5층은 계단(8+4+4=16m, ×1.2=19.2)이 최단이지만
--       계단 회피 시 ×8.0으로 128이 되어 엘리베이터(20m, ×0.8=16)로 갈린다.
--     · INDOOR_PREFERRED: 공학관 101호 → 학생회관 카페는 실외 보행로(합 177)가 최단이나,
--       실외 간선 94m가 ×5.0(=470)로 불어나 총 553이 되므로 실내 연결통로(185)로 갈린다.
--       → 이 두 쌍이 "모드마다 결과가 달라지는지" 수동 검증의 근거다.
--     · SHORTEST와 INDOOR_PREFERRED가 동일 경로를 내는 쌍(103→101)도 일부러 남겼다.
--       API.md §2 "중복 병합 안 함" 규칙을 검증하려면 같은 경로가 나오는 케이스가 필요하다.
--
-- (3) 다중 입구가 의미 있게 갈린다.
--     · 공학관 → 학생회관: 후문(12)이 정문(11)보다 훨씬 가까워 usedSource=12가 된다.
--     · 공학관 → 본관   : 3층 연결통로(13→23)가 최단이라 usedSource=13, usedTarget=23이 된다.
--       같은 출발 노드라도 목적지에 따라 선택 입구가 달라지는 것을 보이기 위함이다.
--
-- (4) 실외 회전이 생긴다(TURN_LEFT/RIGHT 검증용).
--     · 303: 302에서 북진(0°) → 304로 동진(90°), Δ=+90° ≥ τ(45°) → 우회전. 양쪽 간선 모두 실외.
--     · 305: 309에서 북북동(19°) → 31로 동진(90°), Δ=+71° → 우회전.
--     · 반대 방향 주행 시 같은 지점이 좌회전이 된다(간선이 bidirectional).
--     · 307→309→305는 Δ가 각각 20° 미만이라 완만한 곡선으로 흡수된다(회전 step 미생성).
--
-- (5) 실내 회전 억제와 옥외 계단 오분류 방지를 확인할 재료가 있다.
--     실내 간선(is_indoor=true)이 꺾이는 지점이 존재하고, edge_type과 is_indoor가
--     독립임을 보이도록 DOOR·CORRIDOR·STAIR·ELEVATOR·OUTDOOR_PATH가 모두 등장한다.
--
-- (6) 교외 상점(203)에는 간선을 붙이지 않는다.
--     facility.on_campus=false이고 그래프에 연결되지 않아 목적지로 주면 전 모드 실패 → 404.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- §0-1. 좌표 체계 — 실제 홍대 좌표로 통일
-- ─────────────────────────────────────────────────────────────────────────────
-- DATA_MODEL.md §4는 더미 좌표(37.00~37.001)를 예로 들지만, API.md §2 응답 예시는
-- 실제 홍익대 좌표(37.55…, 126.92…)를 쓴다. 두 표기가 섞이면 응답 예시와 시드가 어긋나
-- 검증할 때마다 어느 쪽이 맞는지 되묻게 되므로 **실제 좌표로 통일**한다.
-- 위도 37.55 기준 환산: 0.0001° lat ≈ 11.1m, 0.0001° lng ≈ 8.8m.
-- weight(미터)는 이 환산과 대체로 일치시키되, §0-(2)의 모드 분기가 성립하도록 조정했다.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- §0-2. 층(floor) 부여 규칙 — StepExtractor가 지켜야 할 전제
-- ─────────────────────────────────────────────────────────────────────────────
-- 실외 노드 = 0, 건물 1층 실내 = 1. **지상 출입구(ENTRANCE)는 floor=1**로 둔다.
-- 출입구는 건물 1층의 일부이므로, 문을 통과하는 DOOR 간선 양끝의 floor가 같아진다
-- (11:1 ↔ 401:1). 이렇게 해야 "문을 지났을 뿐인데 층이 바뀌었다"는 가짜 전환이 안 생긴다.
--
-- 다만 실외(0) ↔ 출입구(1) 사이에는 여전히 floor 차이가 남는다. 지면과 1층을 같은 수로
-- 둘 수는 없기 때문이다. 따라서 **FLOOR_CHANGE step은 floor 변화만으로 만들면 안 되고
-- edge_type이 STAIR 또는 ELEVATOR일 때로 한정해야 한다.**
-- ROUTING.md §5도 FLOOR_CHANGE의 transport를 "해당 간선의 edge_type"에서 도출하라고 하므로,
-- STAIR/ELEVATOR가 아닌 간선에서 FLOOR_CHANGE가 나오면 transport를 채울 수 없다 —
-- 즉 이 한정은 문서와 어긋나는 것이 아니라 문서가 이미 함의하는 바다.
-- 3층 연결통로(13·23)도 양쪽 모두 floor=3이라 다리를 건널 때 층 변화가 없다.

-- ─────────────────────────────────────────────────────────────────────────────
-- §1. SYMBOLIC 노드 (건물) — 그래프에 적재되지 않으며 간선을 갖지 않는다
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (1, '공학관',   '공학관',   37.55110, 126.92530, 0, NULL, 'SYMBOLIC', true, NULL, '{}'),
  (2, '본관',     '본관',     37.55215, 126.92520, 0, NULL, 'SYMBOLIC', true, NULL, '{}'),
  (3, '학생회관', '학생회관', 37.55170, 126.92640, 0, NULL, 'SYMBOLIC', true, NULL, '{}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §2. ENTRANCE 노드 — 출입구는 별도 테이블이 아니라 parent를 가진 자식 노드다
--     대표 입구 여부는 properties.isPrimary로 표현한다(DATA_MODEL.md §1).
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (11, '정문',          '정문',          37.55100, 126.92505, 1, 1, 'ENTRANCE', false, NULL, '{"isPrimary": true}'),
  (12, '후문',          '후문',          37.55100, 126.92570, 1, 1, 'ENTRANCE', false, NULL, '{"isPrimary": false}'),
  (13, '3층 연결통로',  '3층 연결통로',  37.55140, 126.92530, 3, 1, 'ENTRANCE', false, NULL, '{"isPrimary": false}'),
  (21, '정문',          '정문',          37.55235, 126.92505, 1, 2, 'ENTRANCE', false, NULL, '{"isPrimary": true}'),
  (22, '후문',          '후문',          37.55240, 126.92545, 1, 2, 'ENTRANCE', false, NULL, '{"isPrimary": false}'),
  (23, '3층 연결통로',  '3층 연결통로',  37.55200, 126.92530, 3, 2, 'ENTRANCE', false, NULL, '{"isPrimary": false}'),
  (31, '정문',          '정문',          37.55170, 126.92620, 1, 3, 'ENTRANCE', false, NULL, '{"isPrimary": true}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §3. 강의실 (room_number 보유, searchable)
--     display_name 파생 규칙: room_number가 있으면 "{parent.name} {room_number}호"
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (101, '공학관 501호', '공학관 501호', 37.55105, 126.92555, 5, 1, 'POI', true, '501', '{}'),
  (102, '공학관 401호', '공학관 401호', 37.55112, 126.92548, 4, 1, 'POI', true, '401', '{}'),
  (103, '공학관 101호', '공학관 101호', 37.55100, 126.92540, 1, 1, 'POI', true, '101', '{}'),
  (104, '본관 501호',   '본관 501호',   37.55220, 126.92535, 5, 2, 'POI', true, '501', '{}'),
  (105, '본관 201호',   '본관 201호',   37.55222, 126.92530, 2, 2, 'POI', true, '201', '{}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §4. 편의시설·교외 상점 노드 (facility 행은 §9에서 부여)
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (201, '학생회관 카페',   '학생회관 카페',   37.55175, 126.92650, 1, 3,    'POI', true, NULL, '{}'),
  (202, '학생회관 편의점', '학생회관 편의점', 37.55165, 126.92652, 1, 3,    'POI', true, NULL, '{}'),
  -- 교외 상점(주변상권). 캠퍼스 그래프에 간선이 없어 라우팅 대상이 아니다.
  (203, '홍대돈까스',      '홍대돈까스',      37.55290, 126.92380, 0, NULL, 'POI', true, NULL, '{}');

-- 랜드마크 POI — step의 landmark 필드 산출 근거(API.md §2 예시의 미술학원에 대응)
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (320, '다윈브이스토리미술학원', '다윈브이스토리미술학원', 37.55140, 126.92480, 0, NULL, 'POI', true, NULL, '{"landmark": true}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §5. 실외 보행 노드 (searchable=false — 자동완성에 새어 나오면 안 된다)
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (301, NULL, NULL, 37.55110, 126.92500, 0, NULL, 'WAYPOINT', false, NULL, '{}'),
  (302, NULL, NULL, 37.55140, 126.92500, 0, NULL, 'JUNCTION', false, NULL, '{}'),
  (303, NULL, NULL, 37.55170, 126.92500, 0, NULL, 'JUNCTION', false, NULL, '{}'),
  (304, NULL, NULL, 37.55170, 126.92560, 0, NULL, 'WAYPOINT', false, NULL, '{}'),
  (305, NULL, NULL, 37.55170, 126.92610, 0, NULL, 'JUNCTION', false, NULL, '{}'),
  (306, NULL, NULL, 37.55205, 126.92500, 0, NULL, 'JUNCTION', false, NULL, '{}'),
  (307, NULL, NULL, 37.55110, 126.92580, 0, NULL, 'WAYPOINT', false, NULL, '{}'),
  (309, NULL, NULL, 37.55140, 126.92597, 0, NULL, 'WAYPOINT', false, NULL, '{}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §6. 공학관 실내 노드 — 층마다 VERTICAL_LINK 하나(DATA_MODEL.md §3.1)
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (401, NULL, NULL, 37.55105, 126.92525, 1, 1, 'JUNCTION',      false, NULL, '{}'),
  (411, NULL, NULL, 37.55110, 126.92535, 1, 1, 'VERTICAL_LINK', false, NULL, '{}'),
  (414, NULL, NULL, 37.55110, 126.92535, 3, 1, 'VERTICAL_LINK', false, NULL, '{}'),
  (412, NULL, NULL, 37.55110, 126.92535, 4, 1, 'VERTICAL_LINK', false, NULL, '{}'),
  (413, NULL, NULL, 37.55110, 126.92535, 5, 1, 'VERTICAL_LINK', false, NULL, '{}'),
  (431, NULL, NULL, 37.55108, 126.92545, 5, 1, 'WAYPOINT',      false, NULL, '{}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §7. 본관 실내 노드
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (501, NULL, NULL, 37.55230, 126.92515, 1, 2, 'JUNCTION',      false, NULL, '{}'),
  (511, NULL, NULL, 37.55225, 126.92520, 1, 2, 'VERTICAL_LINK', false, NULL, '{}'),
  (512, NULL, NULL, 37.55225, 126.92520, 2, 2, 'VERTICAL_LINK', false, NULL, '{}'),
  (514, NULL, NULL, 37.55225, 126.92520, 3, 2, 'VERTICAL_LINK', false, NULL, '{}'),
  (513, NULL, NULL, 37.55225, 126.92520, 5, 2, 'VERTICAL_LINK', false, NULL, '{}'),
  (531, NULL, NULL, 37.55222, 126.92528, 5, 2, 'WAYPOINT',      false, NULL, '{}');

-- ─────────────────────────────────────────────────────────────────────────────
-- §8. 학생회관 실내 노드
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node (id, name, display_name, lat, lng, floor, parent_node_id, node_type, searchable, room_number, properties) VALUES
  (601, NULL, NULL, 37.55170, 126.92640, 1, 3, 'JUNCTION', false, NULL, '{}');

-- BIGSERIAL 시퀀스를 수동 삽입한 최대 id 뒤로 옮긴다.
-- 이 작업을 빠뜨리면 관리자 API의 첫 INSERT가 id=1로 충돌한다.
SELECT setval(pg_get_serial_sequence('node', 'id'), (SELECT max(id) FROM node));

-- ─────────────────────────────────────────────────────────────────────────────
-- §9. facility — 이름·좌표·검색 가능 여부는 node가 갖고 여기엔 속성만 둔다
--     category는 VARCHAR(32)이며 값 집합 미확정이라 Java enum으로 굳히지 않는다
--     (DATA_MODEL.md §2 경고 · SPEC_ALIGNMENT.md §5-5).
--     운영시간·이미지·주소는 확정 전까지 properties JSONB에 둔다(§4-4·§4-5, 구현 범위 밖).
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO facility (node_id, category, on_campus, properties) VALUES
  (201, 'CAFE',              true,  '{}'),
  (202, 'CONVENIENCE_STORE', true,  '{}'),
  (203, 'RESTAURANT',        false, '{"address": "서울 마포구 와우산로"}');

SELECT setval(pg_get_serial_sequence('facility', 'id'), (SELECT max(id) FROM facility));

-- ─────────────────────────────────────────────────────────────────────────────
-- §10. node_alias — 상징 노드 별칭과 개별 노드 별칭을 모두 수용
-- ─────────────────────────────────────────────────────────────────────────────
INSERT INTO node_alias (node_id, alias) VALUES
  (1, '공학관'), (1, 'T동'), (1, 'T'), (1, '공학'),
  (2, '본관'), (2, '대학본부'),
  (3, '학생회관'), (3, '학관'),
  (101, '전자공학과 사무실'),
  (201, '카페');

SELECT setval(pg_get_serial_sequence('node_alias', 'id'), (SELECT max(id) FROM node_alias));

-- ─────────────────────────────────────────────────────────────────────────────
-- §11. edge — SYMBOLIC 노드(1·2·3)는 단 하나의 간선에도 등장하지 않는다
--       is_indoor는 edge_type과 독립이다(DATA_MODEL.md §2): DOOR이면서 실내,
--       STAIR이면서 실외인 조합이 가능하다는 전제를 깨지 않도록 명시적으로 채운다.
-- ─────────────────────────────────────────────────────────────────────────────

-- §11-1. 실외 보행로 (와우산로 및 캠퍼스 보행로)
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (11,  301,  12, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (301, 302,  33, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (302, 303,  33, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (303, 306,  39, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (306, 21,   33, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (22,  306,  50, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  (302, 320,  18, 'OUTDOOR_PATH', false, true, '{"roadName": "와우산로"}'),
  -- 303에서 동쪽으로 갈라지는 학생회관 방면 보행로. 횡단보도 1곳(summary.features.crosswalks).
  (303, 304,  53, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로", "crosswalk": true}'),
  (304, 305,  44, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로"}'),
  (305, 31,    9, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로"}'),
  -- 후문에서 학생회관으로 가는 완만한 곡선 구간(회전 step이 생기면 안 되는 구간)
  (12,  307,  14, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로"}'),
  (307, 309,  36, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로"}'),
  (309, 305,  35, 'OUTDOOR_PATH', false, true, '{"roadName": "캠퍼스 보행로"}');

-- §11-2. 공학관 실내
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (11,  401,   6, 'DOOR',     true, true, '{}'),
  (12,  401,  40, 'DOOR',     true, true, '{}'),
  (401, 411,  10, 'CORRIDOR', true, true, '{"corridorName": "공학관 1층 중앙복도"}'),
  (401, 103,  14, 'CORRIDOR', true, true, '{"corridorName": "공학관 1층 중앙복도"}'),
  (413, 431,   9, 'CORRIDOR', true, true, '{"corridorName": "공학관 5층 복도"}'),
  (431, 101,   9, 'CORRIDOR', true, true, '{"corridorName": "공학관 5층 복도"}'),
  (412, 102,  12, 'CORRIDOR', true, true, '{"corridorName": "공학관 4층 복도"}'),
  (414, 13,   33, 'CORRIDOR', true, true, '{"corridorName": "공학관 3층 복도"}');

-- 공학관 계단·엘리베이터. 같은 VERTICAL_LINK 노드를 계단과 엘리베이터가 공유한다.
-- 가중치 설계: 1층→5층 계단 합 16(×1.2=19.2) < 엘리베이터 20 이므로 SHORTEST는 계단을,
-- STAIR_AVOIDANCE는 계단 128(×8.0) > 엘리베이터 16(×0.8)이므로 엘리베이터를 고른다.
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (411, 414,  8.0, 'STAIR',    true, true, '{}'),
  (414, 412,  4.0, 'STAIR',    true, true, '{}'),
  (412, 413,  4.0, 'STAIR',    true, true, '{}'),
  (411, 414, 15.0, 'ELEVATOR', true, true, '{}'),
  (411, 412, 18.0, 'ELEVATOR', true, true, '{}'),
  (411, 413, 20.0, 'ELEVATOR', true, true, '{}');

-- §11-3. 3층 연결통로(구름다리) — 공학관 ⇄ 본관. 실내 간선이다.
-- EdgeType에 연결통로 전용 종류가 없어 CORRIDOR로 둔다(SPEC_ALIGNMENT.md §5-4 미결).
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (13, 23, 67, 'CORRIDOR', true, true, '{"corridorName": "3층 연결통로"}');

-- §11-4. 본관 실내
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (23,  514, 28, 'CORRIDOR', true, true, '{"corridorName": "본관 3층 복도"}'),
  (21,  501, 11, 'DOOR',     true, true, '{}'),
  (22,  501, 33, 'DOOR',     true, true, '{}'),
  (501, 511,  7, 'CORRIDOR', true, true, '{"corridorName": "본관 1층 중앙복도"}'),
  (513, 531,  8, 'CORRIDOR', true, true, '{"corridorName": "본관 5층 복도"}'),
  (531, 104,  8, 'CORRIDOR', true, true, '{"corridorName": "본관 5층 복도"}'),
  (512, 105, 10, 'CORRIDOR', true, true, '{"corridorName": "본관 2층 복도"}');

INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (511, 512,  4.0, 'STAIR',    true, true, '{}'),
  (512, 514,  4.0, 'STAIR',    true, true, '{}'),
  (514, 513,  8.0, 'STAIR',    true, true, '{}'),
  (511, 512, 10.0, 'ELEVATOR', true, true, '{}'),
  (511, 514, 15.0, 'ELEVATOR', true, true, '{}'),
  (511, 513, 20.0, 'ELEVATOR', true, true, '{}');

-- §11-5. 학생회관 실내
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (31,  601, 18, 'DOOR',     true, true, '{}'),
  (601, 201, 11, 'CORRIDOR', true, true, '{"corridorName": "학생회관 1층 복도"}'),
  (601, 202, 13, 'CORRIDOR', true, true, '{"corridorName": "학생회관 1층 복도"}');

-- §11-6. 공학관 ⇄ 학생회관 실내 연결통로 (INDOOR_PREFERRED 분기의 핵심)
-- 실외 경로(합 177)보다 길게(185) 잡아 SHORTEST는 실외를 고르지만,
-- 실외 간선 94m가 ×5.0으로 불어나면 실내 경로가 이긴다.
INSERT INTO edge (from_node_id, to_node_id, weight, edge_type, is_indoor, bidirectional, properties) VALUES
  (401, 601, 160, 'CORRIDOR', true, true, '{"corridorName": "학생회관 연결통로"}');

SELECT setval(pg_get_serial_sequence('edge', 'id'), (SELECT max(id) FROM edge));
