-- V2의 캠퍼스 예시 데이터는 통합 테스트 fixture로만 사용한다.
-- 이미 배포된 Flyway 이력의 V2를 수정하거나 삭제하면 체크섬 검증이 실패하므로,
-- 런타임에서는 후속 마이그레이션으로 제거한다. test 프로파일은 placeholder를 false로 둔다.
DO $$
BEGIN
  IF ${remove_seed_data} THEN
    -- V2가 만든 간선 id는 1~45다. 이후 사용자가 만든 비레이어 간선까지 지우지 않는다.
    DELETE FROM edge
    WHERE id BETWEEN 1 AND 45
      AND layer_id IS NULL;

    -- 참조 중인 시드 노드는 아래에서 보존될 수 있으므로 종속 fixture는 먼저 명시적으로 없앤다.
    DELETE FROM facility
    WHERE id BETWEEN 1 AND 3
      AND node_id IN (201, 202, 203);

    DELETE FROM node_alias
    WHERE id BETWEEN 1 AND 10
      AND node_id IN (1, 2, 3, 101, 201);

    -- 새 DB에서는 전부 삭제된다. 기존 DB에서 레이어·사용자 노드·사용자 간선이 시드 노드를
    -- 이미 참조한다면 해당 노드만 보존하여 사용자 작업을 깨뜨리지 않는다.
    DELETE FROM node AS seed
    WHERE seed.id IN (
      1, 2, 3,
      11, 12, 13, 21, 22, 23, 31,
      101, 102, 103, 104, 105,
      201, 202, 203, 320,
      301, 302, 303, 304, 305, 306, 307, 309,
      401, 411, 412, 413, 414, 431,
      501, 511, 512, 513, 514, 531,
      601
    )
      AND seed.layer_id IS NULL
      AND NOT EXISTS (
        SELECT 1 FROM map_layer
        WHERE building_node_id = seed.id
      )
      AND NOT EXISTS (
        SELECT 1 FROM node AS child
        WHERE child.parent_node_id = seed.id
          AND child.id NOT IN (
            11, 12, 13, 21, 22, 23, 31,
            101, 102, 103, 104, 105,
            201, 202, 401, 411, 412, 413, 414, 431,
            501, 511, 512, 513, 514, 531, 601
          )
      )
      AND NOT EXISTS (
        SELECT 1 FROM edge
        WHERE from_node_id = seed.id OR to_node_id = seed.id
      );
  END IF;
END $$;
