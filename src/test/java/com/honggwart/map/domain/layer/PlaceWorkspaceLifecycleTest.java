package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.layer.application.GraphTransferService;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.dto.GraphTransferDtos.Request;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.*;
import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.domain.place.domain.PlaceFloor;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PlaceWorkspaceLifecycleTest extends IntegrationTest {
    @Autowired LayerWorkspaceService workspace;
    @Autowired GraphTransferService transfer;
    @Autowired PlaceCommands commands;
    @Autowired PlaceCatalog catalog;
    @Autowired NodeRepository nodes;
    @Autowired EntityManager em;

    @Test
    void v2CoordinateSavePreservesBothDoorsAndCanonicalPlace() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 2);
        map(point(before, f.first()).get("geometry")).put("coordinates", List.of(126.926, 37.552));

        Snapshot saved = workspace.saveSnapshot(f.layer().id(), request(before, 2, null));

        assertThat(catalog.forNode(f.first()).orElseThrow().id()).isEqualTo(f.room());
        assertThat(catalog.forNode(f.second()).orElseThrow().id()).isEqualTo(f.room());
        assertThat(catalog.find(f.room()).orElseThrow().members()).hasSize(2);
        assertThat(nodes.findById(f.first()).orElseThrow().getLng()).isEqualTo(126.926);
        assertThat(saved.protocolVersion()).isEqualTo(2);
        assertThat(map(properties(point(saved, f.first())).get("overlayable"))).doesNotContainKey("placeId");
    }

    @Test
    void v2CannotSilentlyChangeRoomMembershipMetadata() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 2);
        properties(point(before, f.first())).put("roomNumber", "502");

        assertConflict(() -> workspace.saveSnapshot(f.layer().id(), request(before, 2, null)));
    }

    @Test
    void v3ResolvesNewEditorIdsAndPreservesPlacesOmittedFromChanges() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 3);
        UUID newEditor = UUID.randomUUID(), newPlace = UUID.randomUUID();
        features(before).add(feature(newEditor, "새 강의실", "502", 126.927));
        PlaceChange added = new PlaceChange(newPlace, null, "ROOM", "502호", f.building(),
                "5", 5, "502", true, "ACTIVE",
                List.of(new MemberInput(null, newEditor, "ROOM_DOOR", true)), List.of(), null);

        Snapshot saved = workspace.saveSnapshot(f.layer().id(), request(before, 3, new ChangeSet(List.of(added))));

        assertThat(saved.protocolVersion()).isEqualTo(3);
        assertThat(catalog.find(f.room()).orElseThrow().members()).hasSize(2);
        PlaceView created = catalog.find(newPlace).orElseThrow();
        assertThat(created.members()).hasSize(1);
        assertThat(saved.places()).extracting(PlaceView::id).contains(f.room(), newPlace);
        Map<String,Object> meta = map(properties(point(saved, created.legacyNodeId())).get("overlayable"));
        assertThat(meta).containsEntry("placeId", newPlace.toString())
                .containsEntry("placeRole", "ROOM_DOOR").containsEntry("isPrimary", true);
    }

    @Test
    void v3CanUpdatePhysicalAndLogicalRoomMetadataAtomically() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 3);
        features(before).forEach(feature -> properties(feature).put("roomNumber", "502"));
        PlaceView old = catalog.find(f.room()).orElseThrow();
        PlaceChange renamed = new PlaceChange(old.id(), old.version(), old.kind(), "502호", old.buildingPlaceId(),
                old.floor(), old.floorOrder(), "502", old.searchable(), old.status(), members(old), old.aliases(), null);

        workspace.saveSnapshot(f.layer().id(), request(before, 3, new ChangeSet(List.of(renamed))));

        assertThat(catalog.find(f.room()).orElseThrow().roomNumber()).isEqualTo("502");
        assertThat(nodes.findAllById(List.of(f.first(), f.second())))
                .allSatisfy(node -> assertThat(node.getRoomNumber()).isEqualTo("502"));
    }

    @Test
    void representativeDeletionRequiresExplicitReplacement() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 2);
        features(before).removeIf(feature -> nodeId(feature) == f.first());

        assertConflict(() -> workspace.saveSnapshot(f.layer().id(), request(before, 2, null)));
    }

    @Test
    void v3ReselectsRepresentativeBeforeDeletingOldDoor() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 3);
        features(before).removeIf(feature -> nodeId(feature) == f.first());
        PlaceView old = catalog.find(f.room()).orElseThrow();
        PlaceChange keepSecond = change(old, "ACTIVE", List.of(new MemberInput(f.second(), null, "ROOM_DOOR", true)));

        workspace.saveSnapshot(f.layer().id(), request(before, 3, new ChangeSet(List.of(keepSecond))));
        em.flush(); em.clear();

        assertThat(nodes.findById(f.first())).isEmpty();
        PlaceView kept = catalog.find(f.room()).orElseThrow();
        assertThat(kept.legacyNodeId()).isEqualTo(f.second());
        assertThat(kept.members()).hasSize(1);
    }

    @Test
    void v3ArchivesPlaceAndDeletesLayerInTheSameTransaction() {
        Fixture f = fixture();
        PlaceView old = catalog.find(f.room()).orElseThrow();
        ChangeSet archive = new ChangeSet(List.of(change(old, "ARCHIVED", List.of())));

        workspace.delete(f.layer().id(), new DeleteRequest(f.layer().name(), f.snapshot().revision(), 3, archive, Map.of()));
        em.flush(); em.clear();

        PlaceView archived = catalog.find(f.room()).orElseThrow();
        assertThat(archived.status()).isEqualTo("ARCHIVED");
        assertThat(archived.legacyNodeId()).isNull();
        assertThat(archived.members()).isEmpty();
        assertThat(catalog.find(f.building())).isPresent();
        assertThat(nodes.findById(f.first())).isEmpty();
    }

    @Test
    void floorCopyCreatesSeparatePlaceAndPreservesCopiedDoorGrouping() {
        Fixture f = fixture();
        Summary copied = workspace.copy(f.layer().id(), new CopyRequest("복사-" + UUID.randomUUID(),
                f.layer().buildingCode(), f.layer().buildingName(), "6", 6, f.snapshot().revision(), 3));
        List<Long> copiedIds = nodes.findAllByLayerIdOrderById(copied.id()).stream().map(node -> node.getId()).toList();

        assertThat(copiedIds).hasSize(2).doesNotContain(f.first(), f.second());
        PlaceView first = catalog.forNode(copiedIds.getFirst()).orElseThrow();
        PlaceView second = catalog.forNode(copiedIds.getLast()).orElseThrow();
        assertThat(first.id()).isEqualTo(second.id()).isNotEqualTo(f.room());
        assertThat(first.floor()).isEqualTo("6");
        assertThat(first.members()).hasSize(2);
        assertThat(catalog.find(f.room()).orElseThrow().members()).hasSize(2);
    }

    @Test
    void copyingOneFloorOfAMultifloorRoomCopiesOnlyThatFloorsDoors() {
        Fixture f=fixture();
        Snapshot basement=addBasementDoor(f);
        Summary copied=workspace.copy(basement.layerId(),new CopyRequest("복층-복사-"+UUID.randomUUID(),
                f.layer().buildingCode(),f.layer().buildingName(),"6",6,basement.revision(),3));
        List<Long> copiedIds=nodes.findAllByLayerIdOrderById(copied.id()).stream().map(node->node.getId()).toList();

        assertThat(copiedIds).hasSize(1);
        PlaceView copy=catalog.forNode(copiedIds.getFirst()).orElseThrow();
        assertThat(copy.id()).isNotEqualTo(f.room());
        assertThat(copy.members()).hasSize(1);
        assertThat(copy.floor()).isEqualTo("6");
        assertThat(copy.accessFloors()).containsExactly(new PlaceFloor("6",6));
        assertThat(catalog.find(f.room()).orElseThrow().members()).hasSize(3);
        assertThat(catalog.find(f.room()).orElseThrow().accessFloors())
                .containsExactly(new PlaceFloor("B1",-1),new PlaceFloor("5",5));
    }

    @Test
    void deletingPrimaryFloorCanExplicitlyKeepTheRoomOnAnotherFloor() {
        Fixture f=fixture();
        Snapshot basement=addBasementDoor(f);
        long remaining=nodeId(features(basement).getFirst());
        PlaceView old=catalog.find(f.room()).orElseThrow();
        PlaceChange keepBasement=new PlaceChange(old.id(),old.version(),old.kind(),old.displayName(),
                old.buildingPlaceId(),"B1",-1,old.roomNumber(),old.searchable(),old.status(),
                List.of(new MemberInput(remaining,null,"ROOM_DOOR",true)),old.aliases(),null);
        workspace.delete(f.layer().id(),new DeleteRequest(f.layer().name(),f.snapshot().revision(),3,
                new ChangeSet(List.of(keepBasement)),Map.of(basement.layerId(),basement.revision())));
        em.flush();em.clear();

        PlaceView kept=catalog.find(f.room()).orElseThrow();
        assertThat(kept.legacyNodeId()).isEqualTo(remaining);
        assertThat(kept.floor()).isEqualTo("B1");
        assertThat(kept.accessFloors()).containsExactly(new PlaceFloor("B1",-1));
        assertThat(nodes.findById(f.first())).isEmpty();
        assertThat(nodes.findById(f.second())).isEmpty();
        assertThat(workspace.snapshot(basement.layerId(),3).revision()).isEqualTo(basement.revision()+1);
    }

    @Test
    void sharedTransferRejectsClearingRegisteredRoomLocation() {
        Fixture f = fixture();
        Summary shared = workspace.create(new CreateRequest("공용-" + UUID.randomUUID(), null, null, null, null,
                LayerKind.SHARED_PATHS, null));

        assertConflict(() -> transfer.preview(new Request(shared.id(), List.of(f.first()), List.of(), null, null)));
    }

    @Test
    void v3RejectsStalePlaceVersionEvenWhenLayerRevisionMatches() {
        Fixture f = fixture();
        Snapshot before = workspace.snapshot(f.layer().id(), 3);
        PlaceView old = catalog.find(f.room()).orElseThrow();
        PlaceChange same = change(old, old.status(), members(old));
        commands.apply(new ChangeSet(List.of(same)), Map.of());

        assertConflict(() -> workspace.saveSnapshot(f.layer().id(), request(before, 3, new ChangeSet(List.of(same)))));
    }

    private Fixture fixture() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Summary layer = workspace.create(new CreateRequest("장소편집-" + suffix, "WP" + suffix,
                "장소편집동-" + suffix, "5", 5));
        Snapshot snapshot = workspace.saveSnapshot(layer.id(), new SnapshotRequest(layer.revision(),
                collection(feature(UUID.randomUUID(), "501 앞문", "501", 126.925),
                        feature(UUID.randomUUID(), "501 뒷문", "501", 126.9255)), List.of(), 2, null, Map.of()));
        List<Long> ids = features(snapshot).stream().map(PlaceWorkspaceLifecycleTest::nodeId).toList();
        UUID building = UUID.randomUUID(), room = UUID.randomUUID();
        em.flush();
        commands.apply(new ChangeSet(List.of(
                new PlaceChange(building, null, "BUILDING", layer.buildingName(), null, null, null, null, true, "ACTIVE",
                        List.of(new MemberInput(layer.buildingNodeId(), null, "BUILDING_ANCHOR", true)), List.of(), null),
                new PlaceChange(room, null, "ROOM", "501호", building, "5", 5, "501", true, "ACTIVE",
                        List.of(new MemberInput(ids.get(0), null, "ROOM_DOOR", true),
                                new MemberInput(ids.get(1), null, "ROOM_DOOR", false)), List.of(), null))), Map.of());
        return new Fixture(layer, snapshot, building, room, ids.get(0), ids.get(1));
    }

    private Snapshot addBasementDoor(Fixture f) {
        Summary layer=workspace.create(new CreateRequest("복층-지하-"+UUID.randomUUID(),
                f.layer().buildingCode(),f.layer().buildingName(),"B1",-1));
        Snapshot snapshot=workspace.saveSnapshot(layer.id(),new SnapshotRequest(layer.revision(),
                collection(feature(UUID.randomUUID(),"501 지하 문","501",126.926)),List.of(),2,null,Map.of()));
        PlaceView old=catalog.find(f.room()).orElseThrow();
        List<MemberInput> members=new ArrayList<>(members(old));
        members.add(new MemberInput(nodeId(features(snapshot).getFirst()),null,"ROOM_DOOR",false));
        commands.apply(new ChangeSet(List.of(change(old,"ACTIVE",members))),Map.of());
        return snapshot;
    }

    private static PlaceChange change(PlaceView old, String status, List<MemberInput> members) {
        return new PlaceChange(old.id(), old.version(), old.kind(), old.displayName(), old.buildingPlaceId(),
                old.floor(), old.floorOrder(), old.roomNumber(), old.searchable(), status, members, old.aliases(), null);
    }
    private static List<MemberInput> members(PlaceView view) {
        return view.members().stream().map(member -> new MemberInput(member.nodeId(), null, member.role(), member.primary())).toList();
    }
    private static SnapshotRequest request(Snapshot snapshot, int version, ChangeSet changes) {
        return new SnapshotRequest(snapshot.revision(), snapshot.geojson(), List.of(), version,
                snapshot.defaultLocation(), snapshot.referenceRevisions(), changes);
    }
    private static void assertConflict(ThrowingCallable callable) {
        assertThatThrownBy(callable).isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(ErrorCode.PLACE_CONFLICT);
    }
    private static Map<String,Object> point(Snapshot snapshot, long nodeId) {
        return features(snapshot).stream().filter(feature -> nodeId(feature) == nodeId).findFirst().orElseThrow();
    }
    private static long nodeId(Map<String,Object> feature) {
        return ((Number) map(properties(feature).get("overlayable")).get("nodeId")).longValue();
    }
    private static Map<String,Object> properties(Map<String,Object> feature) { return map(feature.get("properties")); }
    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> features(Snapshot snapshot) { return (List<Map<String,Object>>) snapshot.geojson().get("features"); }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object value) { return (Map<String,Object>) value; }
    private static Map<String,Object> collection(Map<String,Object>... features) {
        return new LinkedHashMap<>(Map.of("type", "FeatureCollection", "features", new ArrayList<>(List.of(features))));
    }
    private static Map<String,Object> feature(UUID id, String name, String room, double lng) {
        return new LinkedHashMap<>(Map.of("type", "Feature", "id", id.toString(),
                "properties", new LinkedHashMap<>(Map.of("name", name, "roomNumber", room, "nodeType", "POI", "searchable", true)),
                "geometry", new LinkedHashMap<>(Map.of("type", "Point", "coordinates", List.of(lng, 37.551)))));
    }
    private record Fixture(Summary layer, Snapshot snapshot, UUID building, UUID room, long first, long second) {}
}
