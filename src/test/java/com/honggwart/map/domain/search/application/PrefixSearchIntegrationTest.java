package com.honggwart.map.domain.search.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.helper.IntegrationTest;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Same indexed fixture exercises both production search modes without changing server data. */
class PrefixSearchIntegrationTest extends IntegrationTest {
    private static final long FIRST_ID = 8_360_000L;
    private static final long LAST_ID = FIRST_ID + 10_000;
    private static final Map<String, List<String>> NAMES = new LinkedHashMap<>();
    static {
        for (String code : List.of("A", "B", "C", "D")) NAMES.put(code, List.of("인문사회관"));
        NAMES.put("E", List.of("조형관"));
        NAMES.put("F", List.of("미술학관"));
        NAMES.put("G", List.of("학생회관"));
        NAMES.put("H", List.of("중앙도서관"));
        NAMES.put("I", List.of("과학관"));
        NAMES.put("J", List.of("제3공학관"));
        NAMES.put("K", List.of("제1공학관"));
        NAMES.put("L", List.of("와우관"));
        NAMES.put("MH", List.of("문헌관"));
        NAMES.put("P", List.of("제2공학관"));
        NAMES.put("Q", List.of("정보통신센터"));
        NAMES.put("R", List.of("홍문관"));
        NAMES.put("S", List.of("강당"));
        NAMES.put("T", List.of("제4공학관"));
        NAMES.put("U", List.of("미술종합강의동"));
        NAMES.put("Z1", List.of("제1강의동"));
        NAMES.put("Z2", List.of("이천득관", "제2강의동"));
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ElasticsearchOperations operations;
    @Autowired NodeRepository nodes;
    @Autowired FacilityRepository facilities;
    @Autowired PlaceCatalog places;
    @Autowired NodeIndexer indexer;
    @Autowired PlaceSearchIndexer placeIndexer;
    private final Map<String, Long> buildings = new LinkedHashMap<>();
    private final Map<String, Long> firstRooms = new LinkedHashMap<>();

    @BeforeEach
    void fixture() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            long buildingId = FIRST_ID;
            for (var entry : NAMES.entrySet()) {
                String code = entry.getKey();
                long id = ++buildingId;
                buildings.put(code, id);
                insert(id, code + "동", "SYMBOLIC", null, null);
                place(id, "BUILDING", null, null);
                for (String name : entry.getValue()) alias(id, name);
                // Enough inherited matches to crowd buildings out of the old top ten.
                int count = List.of("A", "B", "C", "D").contains(code) ? 12 : 2;
                for (int offset = 0; offset < count; offset++) {
                    long roomId = id + 100 * (offset + 1);
                    String room = String.valueOf((code.equals("T") ? 501 : code.equals("Z2") ? 201 : 101) + offset);
                    insert(roomId, code + "동 " + room + "호", "POI", id, room);
                    place(roomId, "ROOM", id, room);
                    if (offset == 0) firstRooms.put(code, roomId);
                }
            }
        });
        reindex();
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM place_alias WHERE place_id IN (SELECT id FROM place WHERE legacy_node_id BETWEEN ? AND ?)", FIRST_ID, LAST_ID);
            jdbc.update("DELETE FROM place_node WHERE node_id BETWEEN ? AND ?", FIRST_ID, LAST_ID);
            jdbc.update("DELETE FROM place WHERE legacy_node_id BETWEEN ? AND ?", FIRST_ID, LAST_ID);
            jdbc.update("DELETE FROM node_alias WHERE node_id BETWEEN ? AND ?", FIRST_ID, LAST_ID);
            jdbc.update("DELETE FROM node WHERE id BETWEEN ? AND ?", FIRST_ID, LAST_ID);
        });
        reindex();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void officialNamesAndTheirPrefixesFindBuildingsBeforeRooms(boolean enabled) {
        SearchService search = search(enabled);
        for (var entry : NAMES.entrySet()) {
            for (String name : entry.getValue()) {
                for (String query : List.of(name, name.substring(0, name.length() - 1))) {
                    List<Long> firstFour = search.autocomplete(query, 10).stream().limit(4)
                            .map(NodeSuggestionResponse::nodeId).toList();
                    assertThat(firstFour).as("mode=%s, query=%s", enabled, query)
                            .contains(buildings.get(entry.getKey()));
                }
            }
        }
        assertThat(search.autocomplete("인문사회", 10).subList(0, 4))
                .extracting(NodeSuggestionResponse::nodeId)
                .containsExactly(buildings.get("A"), buildings.get("B"), buildings.get("C"), buildings.get("D"));
        for (String query : List.of("이천득", "제2강의", "제4공학")) {
            long expected = buildings.get(query.equals("제4공학") ? "T" : "Z2");
            assertThat(search.autocomplete(query, 1)).singleElement()
                    .satisfies(hit -> assertThat(hit.nodeId()).isEqualTo(expected));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void exactRoomBeatsBuildingPrefixAndMorphologyStillMatches(boolean enabled) {
        long room = firstRooms.get("A");
        alias(room, "인문사회");
        reindex();
        List<NodeSuggestionResponse> results = search(enabled).autocomplete("인문사회", 10);
        assertThat(results.subList(0, 5)).extracting(NodeSuggestionResponse::nodeId)
                .containsExactly(room, buildings.get("A"), buildings.get("B"), buildings.get("C"), buildings.get("D"));
        // '도서' is not the start of '중앙도서관': this still needs the Nori fallback.
        assertThat(search(enabled).autocomplete("도서", 10)).extracting(NodeSuggestionResponse::nodeId)
                .contains(buildings.get("H"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void normalizationLongPrefixesAndRoomNotationsRemainSearchable(boolean enabled) {
        SearchService search = search(enabled);
        for (String query : List.of("  제4공학관   501호  ", Normalizer.normalize("제4공학관 501호", Normalizer.Form.NFD))) {
            assertThat(search.autocomplete(query, 1)).singleElement()
                    .satisfies(hit -> assertThat(hit.nodeId()).isEqualTo(firstRooms.get("T")));
        }
        assertThat(search.autocomplete("  t동   50  ", 10)).extracting(NodeSuggestionResponse::nodeId)
                .contains(firstRooms.get("T"));
        assertThat(search.autocomplete("T501", 10)).extracting(NodeSuggestionResponse::nodeId).contains(101L);
        for (String query : List.of("이천득관 201호", "제2강의동 201호")) {
            assertThat(search.autocomplete(query, 1)).singleElement()
                    .satisfies(hit -> assertThat(hit.nodeId()).isEqualTo(firstRooms.get("Z2")));
        }
        String longName = "abcdefghijklmnopqrstuvwxyz";
        alias(buildings.get("Q"), longName);
        reindex();
        assertThat(search.autocomplete("  ABCDEFGHIJKLMNOP  ", 1)).singleElement()
                .satisfies(hit -> assertThat(hit.nodeId()).isEqualTo(buildings.get("Q")));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void limitsTiesAndEmptyQueriesAreStable(boolean enabled) {
        SearchService search = search(enabled);
        List<NodeSuggestionResponse> full = search.autocomplete("인문사회", 50);
        assertThat(full).hasSize(50).extracting(NodeSuggestionResponse::nodeId).doesNotHaveDuplicates();
        if (enabled) assertThat(full).extracting(NodeSuggestionResponse::placeId).doesNotHaveDuplicates();
        for (int limit : List.of(1, 10, 50)) {
            assertThat(search.autocomplete("인문사회", limit)).containsExactlyElementsOf(full.subList(0, limit));
        }
        for (String query : List.of("", "   ", "NoSuchPrefixQzxj", "*", "?")) {
            assertThat(search.autocomplete(query, 10)).as("query=%s", query).isEmpty();
        }
        assertThat(search.autocomplete(null, 10)).isEmpty();
    }

    @Test
    void mixedIndicesUseTheSameRanksAndRespectCurrentVisibility() {
        long unmapped = FIRST_ID + 5_000;
        insert(unmapped, "인문사회", "POI", buildings.get("A"), "999");
        reindex();
        SearchService search = search(true);
        List<NodeSuggestionResponse> results = search.autocomplete("인문사회", 10);
        assertThat(results.getFirst().nodeId()).isEqualTo(unmapped);
        assertThat(results.getFirst().placeId()).isNull();
        assertThat(results.subList(1, 5)).extracting(NodeSuggestionResponse::nodeId)
                .containsExactly(buildings.get("A"), buildings.get("B"), buildings.get("C"), buildings.get("D"));

        // Leave ES deliberately stale: eligibility must be applied before each top-N query.
        jdbc.update("UPDATE node SET searchable=false WHERE id=?", unmapped);
        jdbc.update("UPDATE place SET searchable=false WHERE id=?", id(buildings.get("A")));
        jdbc.update("UPDATE place SET status='ARCHIVED' WHERE id=?", id(buildings.get("B")));
        assertThat(search.autocomplete("인문사회", 2)).extracting(NodeSuggestionResponse::nodeId)
                .containsExactly(buildings.get("C"), buildings.get("D"));
        assertThat(search.autocomplete("인문사회", 50)).extracting(NodeSuggestionResponse::nodeId)
                .doesNotContain(unmapped, buildings.get("A"), buildings.get("B"));
    }

    private SearchService search(boolean enabled) {
        return new ESSearchService(operations, nodes, facilities, places, enabled);
    }

    private void reindex() {
        indexer.reindexAll();
        placeIndexer.rebuild();
    }

    private void alias(long node, String value) {
        jdbc.update("INSERT INTO node_alias(node_id,alias) VALUES (?,?)", node, value);
    }

    private void insert(long id, String name, String type, Long parent, String room) {
        jdbc.update("""
                INSERT INTO node(id,name,display_name,lat,lng,floor,floor_order,parent_node_id,node_type,searchable,room_number,properties)
                VALUES (?,?,?,37.551,126.925,'1',1,?, ?,true,?,'{}')
                """, id, name, name, parent, type, room);
    }

    private void place(long node, String kind, Long building, String room) {
        jdbc.update("""
                INSERT INTO place(id,kind,display_name,building_place_id,floor,floor_order,room_number,searchable,legacy_node_id)
                SELECT ?,?,display_name,?,?,?,?,true,id FROM node WHERE id=?
                """, id(node), kind, building == null ? null : id(building), room == null ? null : "1",
                room == null ? null : 1, room, node);
        jdbc.update("INSERT INTO place_node(place_id,node_id,role,is_primary) VALUES (?,?,?,true)",
                id(node), node, kind.equals("BUILDING") ? "BUILDING_ANCHOR" : "ROOM_DOOR");
    }

    private UUID id(long node) { return new UUID(0x3600000000000000L, node); }
}
