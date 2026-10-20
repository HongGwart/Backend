package com.honggwart.map.domain.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.place.domain.event.PlaceChangedEvent;
import com.honggwart.map.domain.search.domain.PlaceDocument;
import com.honggwart.map.domain.search.dto.response.NodeDetailResponse;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.helper.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"app.places.enabled=true", "app.places.search-retry-delay-ms=3600000"})
class PlaceSearchIntegrationTest extends IntegrationTest {
    private static final UUID BUILDING = UUID.fromString("a0000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_BUILDING = UUID.fromString("a0000000-0000-0000-0000-000000000002");
    private static final UUID STUDENT_BUILDING = UUID.fromString("a0000000-0000-0000-0000-000000000003");
    private static final UUID ROOM = UUID.fromString("b0000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_ROOM = UUID.fromString("b0000000-0000-0000-0000-000000000002");
    private static final UUID CAFE = UUID.fromString("c0000000-0000-0000-0000-000000000001");
    private static final long REPRESENTATIVE = 9_000_101L;
    private static final long EXTRA_DOOR = 9_000_102L;
    @Autowired SearchService search;
    @Autowired NodeIndexer indexer;
    @Autowired PlaceIndexSync sync;
    @Autowired SearchIndexFailures failures;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ApplicationEventPublisher events;
    @MockitoSpyBean ElasticsearchOperations operations;
    private TransactionTemplate transaction;

    @BeforeEach
    void fixture() {
        transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            for (long id : List.of(REPRESENTATIVE, EXTRA_DOOR)) jdbc.update("""
                    INSERT INTO node(id,name,display_name,lat,lng,floor,floor_order,parent_node_id,node_type,searchable,room_number,properties)
                    SELECT ?,name,display_name,lat,lng,floor,floor_order,parent_node_id,node_type,searchable,room_number,properties
                    FROM node WHERE id=101
                    """, id);
            place(BUILDING, "BUILDING", "공학관", null, null, null, null, 1);
            member(BUILDING, 1, "BUILDING_ANCHOR", true);
            for (long door : List.of(11L, 12L, 13L)) member(BUILDING, door, "BUILDING_ENTRANCE", false);
            place(OTHER_BUILDING, "BUILDING", "본관", null, null, null, null, 2);
            member(OTHER_BUILDING, 2, "BUILDING_ANCHOR", true);
            place(STUDENT_BUILDING, "BUILDING", "학생회관", null, null, null, null, 3);
            member(STUDENT_BUILDING, 3, "BUILDING_ANCHOR", true);
            member(STUDENT_BUILDING, 31, "BUILDING_ENTRANCE", false);
            place(ROOM, "ROOM", "공학관 501호", BUILDING, "5", 5, "501", REPRESENTATIVE);
            member(ROOM, 101, "ROOM_DOOR", false);
            member(ROOM, REPRESENTATIVE, "ROOM_DOOR", true);
            member(ROOM, EXTRA_DOOR, "ROOM_DOOR", false);
            place(OTHER_ROOM, "ROOM", "본관 501호", OTHER_BUILDING, "5", 5, "501", 104);
            member(OTHER_ROOM, 104, "ROOM_DOOR", true);
            place(CAFE, "FACILITY", "학생회관 카페", STUDENT_BUILDING, "1", 1, null, 201);
            member(CAFE, 201, "FACILITY_ACCESS", true);
            jdbc.update("INSERT INTO place_facility_profile(place_id,category,on_campus) VALUES (?,'RESTAURANT',true)", CAFE);
            jdbc.update("UPDATE facility SET place_id=? WHERE node_id=201", CAFE);
            jdbc.update("INSERT INTO place_alias(place_id,alias) VALUES (?,'공통장소'), (?,'공통장소')", ROOM, OTHER_ROOM);
        });
        indexer.reindexAll();
    }

    @AfterEach
    void cleanup() {
        reset(operations);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE facility SET place_id=null WHERE node_id=201");
            jdbc.update("DELETE FROM place_facility_profile WHERE place_id=?", CAFE);
            jdbc.update("DELETE FROM place_alias");
            jdbc.update("DELETE FROM place_node");
            jdbc.update("DELETE FROM place");
            jdbc.update("DELETE FROM node_alias WHERE alias='시험건물별칭'");
            jdbc.update("DELETE FROM node WHERE id IN (?,?)", REPRESENTATIVE, EXTRA_DOOR);
        });
        failures.clearAll();
    }

    @Test
    void onePlacePerResultPreservesStableLegacyIdAndAllNotations() {
        for (String query : List.of("T501", "t501", "T동 501", "공학관 501")) {
            assertThat(search.autocomplete(query, 10)).filteredOn(hit -> ROOM.equals(hit.placeId()))
                    .singleElement().satisfies(hit -> {
                        assertThat(hit.nodeId()).isEqualTo(REPRESENTATIVE);
                        assertThat(hit.placeKind()).isEqualTo("ROOM");
                        assertThat(hit.entranceCount()).isEqualTo(3);
                    });
        }
        assertThat(search.autocomplete("501호", 10)).extracting(NodeSuggestionResponse::placeId)
                .containsExactlyInAnyOrder(ROOM, OTHER_ROOM);
    }

    @Test
    void limitAndTiesAreAppliedToPlacesRatherThanDoors() {
        List<NodeSuggestionResponse> first = search.autocomplete("공통장소", 2);
        assertThat(first).hasSize(2).extracting(NodeSuggestionResponse::placeId).doesNotHaveDuplicates();
        assertThat(search.autocomplete("공통장소", 2)).isEqualTo(first);
        assertThat(search.autocomplete("공통장소", 1)).containsExactly(first.getFirst());
    }

    @Test
    void oldNodeDetailsKeepRequestedIdentityAndListOnlyTheirPlacesDoors() {
        for (long nodeId : List.of(101L, REPRESENTATIVE)) {
            NodeDetailResponse detail = search.findById(nodeId).orElseThrow();
            assertThat(detail.nodeId()).isEqualTo(nodeId);
            assertThat(detail.nodeType()).isEqualTo("POI");
            assertThat(detail.placeId()).isEqualTo(ROOM);
            assertThat(detail.entrances()).extracting(NodeDetailResponse.EntranceSummary::nodeId)
                    .containsExactly(101L, REPRESENTATIVE, EXTRA_DOOR);
            assertThat(detail.entrances()).allSatisfy(door -> assertThat(door.role()).isEqualTo("ROOM_DOOR"));
        }
        assertThat(search.findById(1).orElseThrow().entrances())
                .extracting(NodeDetailResponse.EntranceSummary::nodeId).containsExactly(11L, 12L, 13L);
        assertThat(search.findById(301).orElseThrow().placeId()).isNull();
        assertThat(search.autocomplete("카페", 10)).singleElement()
                .satisfies(hit -> assertThat(hit.category()).isEqualTo("RESTAURANT"));
        assertThat(search.findById(201).orElseThrow().facility().category()).isEqualTo("RESTAURANT");
    }

    @Test
    void committedBuildingAliasUpdatesRoomTokensButRollbackDoesNot() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO place_alias(place_id,alias) VALUES (?,'검수공학')", BUILDING);
            events.publishEvent(new PlaceChangedEvent(Set.of(BUILDING)));
        });
        assertThat(search.autocomplete("검수공학501", 10)).extracting(NodeSuggestionResponse::placeId).contains(ROOM);
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO place_alias(place_id,alias) VALUES (?,'취소공학')", BUILDING);
            events.publishEvent(new PlaceChangedEvent(Set.of(BUILDING)));
            status.setRollbackOnly();
        });
        assertThat(search.autocomplete("취소공학501", 10)).isEmpty();
    }

    @Test
    void legacyBuildingAliasEventAlsoRefreshesItsRooms() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO node_alias(node_id,alias) VALUES (1,'시험건물별칭')");
            events.publishEvent(new NodePersistedEvent(1));
        });
        assertThat(search.autocomplete("시험건물별칭501", 10)).extracting(NodeSuggestionResponse::placeId).contains(ROOM);
    }

    @Test
    void removingOneDoorKeepsPlaceAndItsStableRepresentative() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM node WHERE id=?", EXTRA_DOOR);
            events.publishEvent(new PlaceChangedEvent(Set.of(ROOM)));
        });
        assertThat(search.autocomplete("T501", 10)).singleElement().satisfies(hit -> {
            assertThat(hit.nodeId()).isEqualTo(REPRESENTATIVE);
            assertThat(hit.entranceCount()).isEqualTo(2);
        });
    }

    @Test
    void canonicalVisibilityIsIndependentOfIndividualDoorSearchFlags() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE node SET searchable=false WHERE id=?", EXTRA_DOOR);
            events.publishEvent(new NodePersistedEvent(EXTRA_DOOR));
        });
        assertThat(search.autocomplete("T501", 10)).hasSize(1);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE place SET searchable=false WHERE id=?", ROOM);
            events.publishEvent(new PlaceChangedEvent(Set.of(ROOM)));
        });
        assertThat(search.autocomplete("T501", 10)).isEmpty();
    }

    @Test
    void rebuildSwitchesAliasAndKeepsPreviousIndexForRollback() {
        Set<String> oldIndices = operations.indexOps(PlaceDocument.class).getAliases(PlaceDocument.ALIAS).keySet();
        assertThat(indexer.reindexAll()).isEqualTo(6);
        Set<String> current = operations.indexOps(PlaceDocument.class).getAliases(PlaceDocument.ALIAS).keySet();
        assertThat(current).hasSize(1).doesNotContainAnyElementsOf(oldIndices);
        for (String previous : oldIndices) assertThat(operations.indexOps(IndexCoordinates.of(previous)).exists()).isTrue();
        assertThat(search.autocomplete("T501", 10)).hasSize(1);
    }

    @Test
    void failedRebuildKeepsOldAliasAndDurableRetryRecovers() {
        Set<String> oldIndices = operations.indexOps(PlaceDocument.class).getAliases(PlaceDocument.ALIAS).keySet();
        doThrow(new IllegalStateException("simulated candidate failure")).when(operations).indexOps(any(IndexCoordinates.class));
        assertThatThrownBy(sync::rebuild).isInstanceOf(IllegalStateException.class);
        assertThat(failures.pending()).contains(SearchIndexFailures.FULL_REBUILD);
        assertThat(operations.indexOps(PlaceDocument.class).getAliases(PlaceDocument.ALIAS).keySet()).isEqualTo(oldIndices);
        assertThat(search.autocomplete("T501", 10)).hasSize(1);
        reset(operations);
        sync.retry();
        assertThat(failures.pending()).isEmpty();
        assertThat(search.autocomplete("T501", 10)).hasSize(1);
    }

    @Test
    void deletedPlaceRetainsRetryTombstoneUntilStaleSearchDocumentIsRemoved() {
        doThrow(new IllegalStateException("simulated deletion failure"))
                .when(operations).delete(ROOM.toString(), PlaceDocument.class);
        transaction.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM place_alias WHERE place_id=?", ROOM);
            jdbc.update("DELETE FROM place_node WHERE place_id=?", ROOM);
            jdbc.update("DELETE FROM place WHERE id=?", ROOM);
            events.publishEvent(new PlaceChangedEvent(Set.of(ROOM)));
        });
        assertThat(failures.pending()).contains(ROOM);
        reset(operations);
        sync.retry();
        assertThat(failures.pending()).isEmpty();
        assertThat(search.autocomplete("T501", 10)).isEmpty();
    }

    @Test
    void archivedPlaceIsRemovedFromSearchWhileNodeDetailsStillResolve() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE place SET status='ARCHIVED' WHERE id=?", ROOM);
            events.publishEvent(new PlaceChangedEvent(Set.of(ROOM)));
        });
        assertThat(search.autocomplete("T501", 10)).isEmpty();
        assertThat(search.findById(101).orElseThrow().placeId()).isEqualTo(ROOM);
    }

    private void place(UUID id, String kind, String name, UUID building, String floor, Integer floorOrder,
                       String room, long representative) {
        jdbc.update("""
                INSERT INTO place(id,kind,display_name,building_place_id,floor,floor_order,room_number,searchable,legacy_node_id)
                VALUES (?,?,?,?,?,?,?,true,?)
                """, id, kind, name, building, floor, floorOrder, room, representative);
    }

    private void member(UUID place, long node, String role, boolean primary) {
        jdbc.update("INSERT INTO place_node(place_id,node_id,role,is_primary) VALUES (?,?,?,?)", place, node, role, primary);
    }
}
