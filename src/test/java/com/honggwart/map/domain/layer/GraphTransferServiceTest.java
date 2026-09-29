package com.honggwart.map.domain.layer;

import static org.assertj.core.api.Assertions.*;
import com.honggwart.map.domain.layer.application.GraphTransferService;
import com.honggwart.map.domain.layer.dto.GraphTransferDtos.*;
import com.honggwart.map.domain.layer.domain.*;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.*;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.*;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class GraphTransferServiceTest extends IntegrationTest {
    @Autowired GraphTransferService service;
    @Autowired NodeRepository nodes;
    @Autowired EdgeRepository edges;
    @Autowired MapLayerRepository layers;
    @Autowired EntityManager em;
    @Autowired AuditingHandler auditing;

    @ParameterizedTest
    @CsvSource({
            "2026-09-29T23:59:59.123456499, 2026-09-29T23:59:59.123456",
            "2026-09-29T23:59:59.123456500, 2026-09-29T23:59:59.123457",
            "2026-09-29T23:59:59.999999500, 2026-09-30T00:00:00"
    })
    void unchangedPreviewSurvivesDatabaseTimestampRounding(LocalDateTime clockTime, LocalDateTime persistedTime) {
        DateTimeProvider original = (DateTimeProvider) ReflectionTestUtils.getField(auditing, "dateTimeProvider");
        auditing.setDateTimeProvider(() -> Optional.of(clockTime));
        try {
            Fixture f = fixture();
            Node a = point(null, null, "야외1", 0);
            Node b = point(null, null, "야외2", 1);
            Edge ab = edge(null, a, b, null, 0);
            em.flush();
            // Linux clocks can retain nanoseconds here, before execute refreshes from PostgreSQL.
            assertThat(a.getUpdatedAt()).isEqualTo(clockTime);
            assertThat(ab.getUpdatedAt()).isEqualTo(clockTime);
            Preview preview = service.preview(request(f.target, List.of(a.getId(), b.getId()), List.of()));

            service.execute(confirm(preview, preview.nodeIds(), List.of()));
            em.flush(); em.clear();

            Node moved = nodes.findById(a.getId()).orElseThrow();
            Edge movedEdge = edges.findById(ab.getId()).orElseThrow();
            assertThat(moved.getUpdatedAt()).isEqualTo(persistedTime);
            assertThat(movedEdge.getUpdatedAt()).isEqualTo(persistedTime);
            assertThat(moved.getLayer().getId()).isEqualTo(f.target.getId());
            assertThat(movedEdge.getLayer().getId()).isEqualTo(f.target.getId());
            assertThat(movedEdge.getWeight()).isEqualTo(7.5);
        } finally {
            auditing.setDateTimeProvider(original);
        }
    }

    @Test
    void movingIntermediateNodePreservesIdsAliasesFacilitiesAndManualCosts() {
        Fixture f = fixture();
        Node a = point(f.source, f.building, "입구", 0);
        Node b = point(f.source, f.building, "외곽 계단", 1);
        Node c = point(f.source, f.building, "입구2", 2);
        UUID featureId = UUID.randomUUID();
        Edge ab = edge(f.source, a, b, featureId, 0);
        Edge bc = edge(f.source, b, c, featureId, 1);
        NodeAlias alias = NodeAlias.builder().node(b).alias("외곽 계단 별칭").build();
        Facility facility = Facility.builder().node(b).category("stairs").onCampus(true).build();
        em.persist(alias); em.persist(facility); em.flush();
        UUID editorId = b.getEditorId();
        Preview preview = service.preview(request(f.target, List.of(b.getId()), List.of()));
        assertThat(preview.nodeIds()).containsExactly(b.getId());
        assertThat(preview.edgeIds()).containsExactly(ab.getId(), bc.getId());
        assertThat(preview.retainedNodeIds()).containsExactly(a.getId(), c.getId());
        assertThat(b.getLayer().getId()).isEqualTo(f.source.getId());

        Preview done = service.execute(confirm(preview, List.of(b.getId()), List.of()));
        em.flush(); em.clear();
        Node moved = nodes.findById(b.getId()).orElseThrow();
        assertThat(moved.getLayer().getId()).isEqualTo(f.target.getId());
        assertThat(moved.getEditorId()).isEqualTo(editorId);
        assertThat(moved.getParentNode()).isNull();
        assertThat(moved.getFloor()).isEqualTo("0");
        assertThat(em.find(NodeAlias.class, alias.getId()).getNode().getId()).isEqualTo(b.getId());
        assertThat(em.find(Facility.class, facility.getId()).getNode().getId()).isEqualTo(b.getId());
        for (long id : preview.edgeIds()) {
            Edge movedEdge = edges.findById(id).orElseThrow();
            assertThat(movedEdge.getLayer().getId()).isEqualTo(f.target.getId());
            assertThat(movedEdge.getWeight()).isEqualTo(7.5);
            assertThat(movedEdge.getWeightMode()).isEqualTo(WeightMode.MANUAL);
        }
        assertThat(done.updatedRevisions().get(f.source.getId())).isEqualTo(1L);
        assertThat(nodes.findById(a.getId()).orElseThrow().getLayer().getId()).isEqualTo(f.source.getId());
    }

    @Test
    void partialChainTransferDoesNotJoinDisconnectedRemainingSegments() {
        Fixture f = fixture();
        List<Node> points = new ArrayList<>();
        for (int i=0; i<5; i++) points.add(point(f.source, f.building, "점"+i, i));
        UUID featureId = UUID.randomUUID();
        List<Edge> chain = new ArrayList<>();
        for (int i=0; i<4; i++) chain.add(edge(f.source, points.get(i), points.get(i+1), featureId, i));
        em.flush();
        Preview preview = service.preview(request(f.target, List.of(), List.of(chain.get(1).getId())));
        service.execute(confirm(preview, List.of(), List.of(chain.get(1).getId())));
        assertThat(chain.get(0).getEditorFeatureId()).isNotEqualTo(chain.get(2).getEditorFeatureId());
        assertThat(chain.get(2).getEditorFeatureId()).isEqualTo(chain.get(3).getEditorFeatureId());
        assertThat(chain.get(2).getEditorSegmentIndex()).isZero();
        assertThat(chain.get(3).getEditorSegmentIndex()).isEqualTo(1);
        assertThat(chain.get(1).getLayer().getId()).isEqualTo(f.target.getId());
        assertThat(points).allSatisfy(n -> assertThat(n.getLayer().getId()).isEqualTo(f.source.getId()));
    }

    @Test
    void stalePreviewOfUnassignedDataIsRejectedWithoutAdoptingAnything() {
        Fixture f = fixture();
        Node a = point(null, null, "야외1", 0);
        Node b = point(null, null, "야외2", 1);
        Edge ab = edge(null, a, b, null, 0);
        em.flush();
        Preview preview = service.preview(request(f.target, List.of(a.getId(), b.getId()), List.of()));
        ab.setWeight(15); em.flush();
        assertThatThrownBy(() -> service.execute(confirm(preview, preview.nodeIds(), List.of())))
                .isInstanceOfSatisfying(CustomException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT));
        assertThat(a.getLayer()).isNull();
        assertThat(b.getLayer()).isNull();
        assertThat(ab.getLayer()).isNull();
        assertThat(f.target.getRevision()).isZero();
    }

    @Test
    void changedThenRestoredUnassignedDataStillInvalidatesPreview() {
        DateTimeProvider original = (DateTimeProvider) ReflectionTestUtils.getField(auditing, "dateTimeProvider");
        LocalDateTime clockTime = LocalDateTime.of(2026, 9, 29, 12, 0);
        auditing.setDateTimeProvider(() -> Optional.of(clockTime));
        try {
            Fixture f = fixture();
            Node a = point(null, null, "야외1", 0);
            Node b = point(null, null, "야외2", 1);
            Edge ab = edge(null, a, b, null, 0);
            em.flush();
            Preview preview = service.preview(request(f.target, List.of(a.getId(), b.getId()), List.of()));
            auditing.setDateTimeProvider(() -> Optional.of(clockTime.plusSeconds(1)));
            ab.setWeight(15); em.flush();
            ab.setWeight(7.5); em.flush();

            assertThatThrownBy(() -> service.execute(confirm(preview, preview.nodeIds(), List.of())))
                    .isInstanceOfSatisfying(CustomException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT));
            assertThat(a.getLayer()).isNull();
            assertThat(b.getLayer()).isNull();
            assertThat(ab.getLayer()).isNull();
            assertThat(f.target.getRevision()).isZero();
        } finally {
            auditing.setDateTimeProvider(original);
        }
    }

    @Test
    void unassignedEndpointsMustBeExplicitlySelectedAndAreAdoptedWithoutDuplication() {
        Fixture f = fixture();
        Node a = point(null, null, "야외1", 0);
        Node b = point(null, null, "야외2", 1);
        Edge ab = edge(null, a, b, null, 0);
        em.flush();
        assertThat(service.candidates(null).nodes()).extracting(NodeCandidate::nodeId).contains(a.getId(), b.getId());
        assertThatThrownBy(() -> service.preview(request(f.target, List.of(a.getId()), List.of())))
                .isInstanceOf(CustomException.class).hasMessageContaining("레이어 없는 끝점");
        long count = nodes.count();
        Preview preview = service.preview(request(f.target, List.of(a.getId(), b.getId()), List.of()));
        service.execute(confirm(preview, preview.nodeIds(), List.of()));
        assertThat(nodes.count()).isEqualTo(count);
        assertThat(ab.getLayer().getId()).isEqualTo(f.target.getId());
        assertThat(service.candidates(null).nodes()).extracting(NodeCandidate::nodeId).doesNotContain(a.getId(), b.getId());
    }

    @Test
    void changedLayerRevisionInvalidatesPreview() {
        Fixture f = fixture();
        Node node = point(f.source, f.building, "계단", 0); em.flush();
        Preview preview = service.preview(request(f.target, List.of(node.getId()), List.of()));
        f.source.setRevision(1); em.flush();
        assertThatThrownBy(() -> service.execute(confirm(preview, preview.nodeIds(), List.of())))
                .isInstanceOfSatisfying(CustomException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT));
        assertThat(node.getLayer().getId()).isEqualTo(f.source.getId());
    }

    private Fixture fixture() {
        String suffix = UUID.randomUUID().toString();
        Node building = nodes.save(Node.builder().name("이전동-"+suffix).nodeType(NodeType.SYMBOLIC)
                .floor("0").floorOrder(0).lat(37).lng(126).build());
        MapLayer source = layers.save(MapLayer.builder().name("도면-"+suffix).buildingNode(building)
                .floor("2").floorOrder(2).kind(LayerKind.FLOOR_PLAN).build());
        MapLayer target = layers.save(MapLayer.builder().name("공용-"+suffix).kind(LayerKind.SHARED_PATHS).build());
        return new Fixture(building, source, target);
    }
    private Node point(MapLayer layer, Node parent, String name, int offset) {
        return nodes.save(Node.builder().name(name).layer(layer).parentNode(parent).editorId(UUID.randomUUID())
                .floor(parent == null ? "0" : "2").floorOrder(parent == null ? 0 : 2)
                .nodeType(NodeType.WAYPOINT).lat(37.55).lng(126.92+offset*0.0001).build());
    }
    private Edge edge(MapLayer layer, Node a, Node b, UUID featureId, int index) {
        return edges.save(Edge.builder().layer(layer).fromNode(a).toNode(b).editorId(UUID.randomUUID())
                .editorFeatureId(featureId).editorSegmentIndex(index).weight(7.5).weightMode(WeightMode.MANUAL)
                .edgeType(EdgeType.STAIR).indoor(false).bidirectional(true).build());
    }
    private Request request(MapLayer target, List<Long> ns, List<Long> es) { return new Request(target.getId(), ns, es, null, null); }
    private Request confirm(Preview preview, List<Long> ns, List<Long> es) {
        return new Request(preview.targetLayerId(), ns, es, preview.expectedRevisions(), preview.previewToken());
    }
    private record Fixture(Node building, MapLayer source, MapLayer target) {}
}
