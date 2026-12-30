package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.OverlayImage;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.helper.IntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@RecordApplicationEvents
class LayerPerformanceRegressionTest extends IntegrationTest {
    @Autowired LayerWorkspaceService service;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired ApplicationEvents events;

    @Test
    void snapshotAndTransformSaveNeverHydrateOriginalImageBytes() {
        Summary layer = create();
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean previouslyEnabled = statistics.isStatisticsEnabled();
        try {
            byte[] original = new byte[2 * 1024 * 1024];
            new java.util.Random(42).nextBytes(original);
            ImageMeta image = service.uploadImage(layer.id(), layer.revision(),
                    new MockMultipartFile("file", "floor.png", "image/png", original), 2);
            statistics.setStatisticsEnabled(true);
            statistics.clear();

            Snapshot snapshot = service.snapshot(layer.id(), 2);
            assertThat(snapshot.images()).containsExactly(image);
            Map<String,Object> geo = Map.of("lng", 126.92, "lat", 37.55, "zoom", 20);
            ImageTransform transform = new ImageTransform(image.id(), 0.5, 2, 90, 12, 34, 1000, 800, geo);
            Snapshot saved = service.saveSnapshot(layer.id(), new SnapshotRequest(snapshot.revision(),
                    snapshot.geojson(), List.of(transform), 2, snapshot.defaultLocation(), Map.of()));
            assertThat(statistics.getEntityStatistics(OverlayImage.class.getName()).getLoadCount()).isZero();
            assertThat(saved.images()).singleElement().satisfies(updated -> {
                assertThat(updated.opacity()).isEqualTo(0.5);
                assertThat(updated.scale()).isEqualTo(2);
                assertThat(updated.geo()).isEqualTo(geo);
                assertThat(updated.contentHash()).isEqualTo(image.contentHash());
            });
            assertThat(service.image(layer.id(), image.id()).getContent()).isEqualTo(original);

            ImageTransform absent = new ImageTransform(UUID.randomUUID(), 1, 1, 0, 0, 0, 1, 1, Map.of());
            assertThatThrownBy(() -> service.saveSnapshot(layer.id(), new SnapshotRequest(saved.revision(),
                    saved.geojson(), List.of(absent), 2, saved.defaultLocation(), Map.of())))
                    .isInstanceOf(CustomException.class);
            assertThat(service.snapshot(layer.id(), 2).revision()).isEqualTo(saved.revision());
        } finally {
            statistics.setStatisticsEnabled(previouslyEnabled);
            delete(layer.id());
        }
    }

    @Test
    void unchangedNodesAreNotReindexedAndRevisionPollingDoesNotHydrateGraph() {
        Summary layer = create();
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean previouslyEnabled = statistics.isStatisticsEnabled();
        try {
            Snapshot first = service.saveSnapshot(layer.id(), new SnapshotRequest(layer.revision(),
                    collection(point(), point()), List.of(), 2, layer.defaultLocation(), Map.of()));
            events.clear();
            Snapshot unchanged = service.saveSnapshot(layer.id(), new SnapshotRequest(first.revision(),
                    first.geojson(), List.of(), 2, first.defaultLocation(), Map.of()));
            assertThat(events.stream(NodePersistedEvent.class)).isEmpty();

            @SuppressWarnings("unchecked")
            var features = (List<Map<String,Object>>) unchanged.geojson().get("features");
            @SuppressWarnings("unchecked")
            var properties = (Map<String,Object>) features.getFirst().get("properties");
            properties.put("data", Map.of("overlayableMark", "A"));
            service.saveSnapshot(layer.id(), new SnapshotRequest(unchanged.revision(), unchanged.geojson(),
                    List.of(), 2, unchanged.defaultLocation(), Map.of()));
            assertThat(events.stream(NodePersistedEvent.class)).hasSize(1);

            statistics.setStatisticsEnabled(true);
            statistics.clear();
            Revision revision = service.revision(layer.id(), 2);
            assertThat(revision.revision()).isEqualTo(unchanged.revision() + 1);
            assertThat(revision.referenceRevisions()).isEmpty();
            assertThat(statistics.getEntityStatistics(Node.class.getName()).getLoadCount()).isZero();
            assertThat(statistics.getEntityStatistics(Edge.class.getName()).getLoadCount()).isZero();
            assertThat(statistics.getEntityStatistics(OverlayImage.class.getName()).getLoadCount()).isZero();
        } finally {
            statistics.setStatisticsEnabled(previouslyEnabled);
            delete(layer.id());
        }
    }

    private Summary create() {
        String key = UUID.randomUUID().toString();
        return service.create(new CreateRequest("performance-" + key, "P-" + key, "Performance", "1", 1));
    }

    private void delete(long id) {
        Snapshot snapshot = service.snapshot(id, 2);
        Summary layer = service.list(2).stream().filter(item -> item.id() == id).findFirst().orElseThrow();
        service.delete(id, new DeleteRequest(layer.name(), snapshot.revision(), 2));
    }

    private Map<String,Object> point() {
        return new LinkedHashMap<>(Map.of("type", "Feature", "id", UUID.randomUUID().toString(),
                "geometry", Map.of("type", "Point", "coordinates", List.of(126.92, 37.55)),
                "properties", new LinkedHashMap<>(Map.of("nodeType", "WAYPOINT"))));
    }

    @SafeVarargs
    private Map<String,Object> collection(Map<String,Object>... features) {
        return Map.of("type", "FeatureCollection", "features", new ArrayList<>(List.of(features)));
    }
}
