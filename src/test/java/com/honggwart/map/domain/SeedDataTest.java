package com.honggwart.map.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.honggwart.map.support.IntegrationTestSupport;

/**
 * V2 시드 데이터 검증 — DATA_MODEL.md "검증 &gt; 통합 검증"의 SQL을 그대로 테스트로 옮긴 것.
 *
 * <p>수동 psql 확인으로 끝내지 않고 테스트로 고정하는 이유: 시드는 이후 모든 검색·라우팅
 * 통합 테스트의 전제라서, 조용히 깨지면 엉뚱한 곳에서 실패가 터진다. 여기서 먼저 깨지게 한다.
 */
class SeedDataTest extends IntegrationTestSupport {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("시드 규모가 DATA_MODEL.md §4 기대치를 만족한다")
    void seedCountsMatchExpectations() {
        Map<String, Object> counts = jdbcTemplate.queryForMap("""
                SELECT
                  (SELECT count(*) FROM node)                              AS nodes,
                  (SELECT count(*) FROM node WHERE searchable)             AS searchable_nodes,
                  (SELECT count(*) FROM node WHERE node_type = 'SYMBOLIC') AS symbolic_nodes,
                  (SELECT count(*) FROM node WHERE node_type = 'ENTRANCE') AS entrances,
                  (SELECT count(*) FROM node_alias)                        AS aliases,
                  (SELECT count(*) FROM facility)                          AS facilities,
                  (SELECT count(*) FROM edge)                              AS edges
                """);

        assertThat(count(counts, "nodes")).isBetween(28L, 45L);
        assertThat(count(counts, "searchable_nodes")).isGreaterThanOrEqualTo(8L);
        assertThat(count(counts, "symbolic_nodes")).isBetween(2L, 3L);
        assertThat(count(counts, "entrances")).isGreaterThanOrEqualTo(5L);
        assertThat(count(counts, "aliases")).isGreaterThanOrEqualTo(5L);
        assertThat(count(counts, "facilities")).isGreaterThanOrEqualTo(2L);
        assertThat(count(counts, "edges")).isBetween(40L, 60L);
    }

    @Test
    @DisplayName("불변식: SYMBOLIC 노드에는 간선이 하나도 붙어 있지 않다")
    void symbolicNodesHaveNoEdges() {
        Long violations = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM edge e
                  JOIN node n ON n.id IN (e.from_node_id, e.to_node_id)
                 WHERE n.node_type = 'SYMBOLIC'
                """, Long.class);

        // 붙이는 순간 정문 → 공학관 → 후문 같은 0비용 관통 경로가 생긴다(DATA_MODEL.md §1).
        assertThat(violations).isZero();
    }

    @Test
    @DisplayName("공학관은 ENTRANCE 자식 3개를 갖고 대표 입구가 정확히 하나다")
    void engineeringBuildingHasThreeEntrances() {
        List<Map<String, Object>> entrances = jdbcTemplate.queryForList("""
                SELECT name, properties ->> 'isPrimary' AS is_primary
                  FROM node
                 WHERE parent_node_id = 1 AND node_type = 'ENTRANCE'
                 ORDER BY id
                """);

        assertThat(entrances).hasSize(3);
        assertThat(entrances).extracting(row -> row.get("name"))
                .containsExactly("정문", "후문", "3층 연결통로");
        assertThat(entrances).filteredOn(row -> "true".equals(row.get("is_primary"))).hasSize(1);
    }

    @Test
    @DisplayName("display_name 파생 규칙: room_number가 있으면 '{parent.name} {room}호'")
    void displayNameFollowsDerivationRule() {
        List<Map<String, Object>> mismatched = jdbcTemplate.queryForList("""
                SELECT n.id, n.display_name, p.name AS parent_name, n.room_number
                  FROM node n JOIN node p ON p.id = n.parent_node_id
                 WHERE n.room_number IS NOT NULL
                   AND n.display_name IS DISTINCT FROM (p.name || ' ' || n.room_number || '호')
                """);

        assertThat(mismatched).isEmpty();
    }

    @Test
    @DisplayName("검색 대상이 아닌 보행 노드는 이름을 갖지 않는다")
    void nonSearchableTraversalNodesHaveNoName() {
        Long named = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM node
                 WHERE node_type IN ('WAYPOINT', 'JUNCTION', 'VERTICAL_LINK')
                   AND (name IS NOT NULL OR searchable)
                """, Long.class);

        assertThat(named).isZero();
    }

    @Test
    @DisplayName("교외 상점은 on_campus=false이며 그래프에 간선이 없다")
    void offCampusShopIsDisconnectedFromGraph() {
        List<Long> offCampusNodeIds = jdbcTemplate.queryForList(
                "SELECT node_id FROM facility WHERE NOT on_campus", Long.class);
        assertThat(offCampusNodeIds).isNotEmpty();

        for (Long nodeId : offCampusNodeIds) {
            Long degree = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM edge WHERE from_node_id = ? OR to_node_id = ?",
                    Long.class, nodeId, nodeId);
            // 간선이 없으므로 목적지로 주면 전 모드 실패 → API.md §4에 따라 404가 된다.
            assertThat(degree).as("node %d degree", nodeId).isZero();
        }
    }

    @Test
    @DisplayName("시퀀스가 수동 삽입한 id 뒤로 옮겨져 신규 INSERT가 충돌하지 않는다")
    void sequencesAdvancedPastSeededIds() {
        Long newNodeId = jdbcTemplate.queryForObject("""
                INSERT INTO node (name, lat, lng, floor, node_type, searchable)
                VALUES ('시퀀스 확인용', 37.5, 126.9, 0, 'WAYPOINT', false)
                RETURNING id
                """, Long.class);

        Long maxSeeded = jdbcTemplate.queryForObject(
                "SELECT max(id) FROM node WHERE id <> ?", Long.class, newNodeId);
        assertThat(newNodeId).isGreaterThan(maxSeeded);

        jdbcTemplate.update("DELETE FROM node WHERE id = ?", newNodeId);
    }

    private static long count(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }
}
