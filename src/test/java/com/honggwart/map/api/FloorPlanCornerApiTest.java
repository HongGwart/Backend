package com.honggwart.map.api;

import static com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.*;
import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.honggwart.map.domain.layer.application.FloorPlanCornerService;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.dao.FloorPlanCornersRepository;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.node.application.AdminNodeService;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@TestPropertySource(properties = "honggwart.admin.api-key=swagger-test-key")
class FloorPlanCornerApiTest extends IntegrationTest {
    private static final String KEY_HEADER = "X-Honggwart-Admin-Key";
    private static final String KEY = "swagger-test-key";
    private static final List<Point> POINTS = List.of(
            new Point(126.925123456789, 37.551123456789),
            new Point(126.926987654321, 37.552987654321));

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired LayerWorkspaceService workspace;
    @Autowired FloorPlanCornerService service;
    @Autowired FloorPlanCornersRepository corners;
    @Autowired AdminNodeService nodes;
    private final Set<Long> layerIds = new LinkedHashSet<>();
    private final Set<Long> buildingIds = new LinkedHashSet<>();

    @AfterEach
    void cleanup() {
        for (Summary layer : workspace.list()) {
            if (layerIds.contains(layer.id())) {
                workspace.delete(layer.id(), new DeleteRequest(layer.name(), layer.revision(), 2));
            }
        }
        for (Long buildingId : buildingIds) nodes.deleteNode(buildingId);
    }

    @Test
    void publicReadReturnsExplicitUnsetStateAndPostRequiresAdminKey() throws Exception {
        Summary layer = createLayer();
        mvc.perform(get(readPath(layer.id())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.layerId").value(layer.id()))
                .andExpect(jsonPath("$.revision").value(0))
                .andExpect(jsonPath("$.imageId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.points").isEmpty());
        mvc.perform(post(writePath(layer.id())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(readPath(layer.id())).header("Origin", "https://geojson.io"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://geojson.io"));
    }

    @Test
    void postPersistsExactOrderPrecisionAndReplacesBothPoints() throws Exception {
        Summary layer = createLayer();
        UUID image = upload(layer.id());
        mvc.perform(post(writePath(layer.id())).header(KEY_HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new SaveRequest(1L, image, POINTS))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.imageId").value(image.toString()))
                .andExpect(jsonPath("$.points[0].longitude").value(POINTS.getFirst().longitude()));
        assertThat(service.get(layer.id()).points()).containsExactlyElementsOf(POINTS);
        List<Point> reversed = List.of(POINTS.get(1), POINTS.get(0));
        service.save(layer.id(), new SaveRequest(2L, image, reversed));
        mvc.perform(get(readPath(layer.id()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.points[0].latitude").value(POINTS.get(1).latitude()))
                .andExpect(jsonPath("$.points[1].longitude").value(POINTS.get(0).longitude()));
        assertThat(corners.count()).isEqualTo(1);
    }

    @Test
    void separateLayersAndCombinedFloorPlanKeepIndependentPoints() throws Exception {
        Summary first = createLayer(), combined = createLayer();
        String code = "SECOND-" + UUID.randomUUID().toString().substring(0, 8);
        Summary updated = workspace.updateLocations(combined.id(), new LocationsRequest(0, List.of(
                new LocationInput(combined.buildingCode(), combined.buildingName(), "1", 1),
                new LocationInput(code, code, "1", 1))));
        updated.locations().forEach(l -> buildingIds.add(l.buildingNodeId()));
        UUID firstImage = upload(first.id()), combinedImage = upload(combined.id());
        service.save(first.id(), new SaveRequest(1L, firstImage, POINTS));
        service.save(combined.id(), new SaveRequest(2L, combinedImage, POINTS.reversed()));
        assertThat(service.get(first.id()).points()).isEqualTo(POINTS);
        assertThat(service.get(combined.id()).points()).isEqualTo(POINTS.reversed());
    }

    @Test
    void snapshotsPreserveCornersAndShareRevisionConflictProtection() throws Exception {
        Summary layer = createLayer();
        UUID image = upload(layer.id());
        Snapshot before = workspace.snapshot(layer.id());
        service.save(layer.id(), new SaveRequest(before.revision(), image, POINTS));
        assertThatThrownBy(() -> workspace.saveSnapshot(layer.id(),
                new SnapshotRequest(before.revision(), before.geojson(), List.of())))
                .isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT);
        Snapshot saved = workspace.saveSnapshot(layer.id(),
                new SnapshotRequest(2, before.geojson(), List.of()));
        assertThat(service.get(layer.id()).revision()).isEqualTo(saved.revision());
        assertThat(service.get(layer.id()).points()).isEqualTo(POINTS);
        mvc.perform(post(writePath(layer.id())).header(KEY_HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new SaveRequest(2L, image, POINTS.reversed()))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("LAYER_CONFLICT"));
        assertThat(service.get(layer.id()).points()).isEqualTo(POINTS);
    }

    @Test
    void deletingSelectedImageClearsCornersButDeletingAnotherImageDoesNot() {
        Summary layer = createLayer();
        UUID selected = upload(layer.id()), another = upload(layer.id());
        service.save(layer.id(), new SaveRequest(2L, selected, POINTS));
        workspace.deleteImage(layer.id(), another, 3);
        assertThat(service.get(layer.id()).points()).isEqualTo(POINTS);
        workspace.deleteImage(layer.id(), selected, 4);
        assertThat(service.get(layer.id())).isEqualTo(new Response(layer.id(), 5, null, List.of()));
        assertThat(corners.existsById(layer.id())).isFalse();
    }

    @Test
    void copyStartsUnsetAndLayerDeletionCascadesCorners() {
        Summary layer = createLayer();
        UUID image = upload(layer.id());
        service.save(layer.id(), new SaveRequest(1L, image, POINTS));
        Summary copy = workspace.copy(layer.id(), new CopyRequest("copy-" + UUID.randomUUID(),
                layer.buildingCode(), layer.buildingName(), "2", 2, 2));
        layerIds.add(copy.id());
        assertThat(service.get(copy.id()).points()).isEmpty();
        assertThat(service.get(copy.id()).imageId()).isNull();
        workspace.delete(layer.id(), new DeleteRequest(layer.name(), 2));
        assertThat(corners.existsById(layer.id())).isFalse();
    }

    @Test
    void missingLayerUnsupportedLayerAndForeignImageAreRejected() throws Exception {
        mvc.perform(get(readPath(Long.MAX_VALUE))).andExpect(status().isNotFound());
        mvc.perform(post(writePath(Long.MAX_VALUE)).header(KEY_HEADER, KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(new SaveRequest(0L, UUID.randomUUID(), POINTS))))
                .andExpect(status().isNotFound());
        Summary shared = workspace.create(new CreateRequest("shared-" + UUID.randomUUID(), null,
                null, null, null, LayerKind.SHARED_PATHS, List.of()));
        layerIds.add(shared.id());
        mvc.perform(get(readPath(shared.id()))).andExpect(status().isBadRequest());
        Summary owner = createLayer(), other = createLayer();
        UUID image = upload(owner.id());
        for (long id : List.of(shared.id(), other.id())) {
            mvc.perform(post(writePath(id)).header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(new SaveRequest(0L, image, POINTS))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }
        assertThat(service.get(other.id()).revision()).isZero();
    }

    @Test
    void invalidBodiesNeverChangeRevisionOrStoredPoints() throws Exception {
        Summary layer = createLayer();
        UUID image = upload(layer.id());
        service.save(layer.id(), new SaveRequest(1L, image, POINTS));
        String valid = mapper.writeValueAsString(new SaveRequest(2L, image, POINTS));
        List<String> bodies = new ArrayList<>(List.of("{}", "{", valid.replace(image.toString(), "not-a-uuid"),
                "{\"imageId\":\"" + image + "\",\"points\":[]}"));
        for (Object invalidPoints : List.of(List.of(), List.of(POINTS.getFirst()),
                List.of(POINTS.getFirst(), POINTS.getFirst()), List.of(POINTS.getFirst(), POINTS.get(1), POINTS.getFirst()),
                Arrays.asList(null, POINTS.getFirst()),
                List.of(new Point(181.0, 37.0), POINTS.get(1)),
                List.of(new Point(126.0, -91.0), POINTS.get(1)),
                List.of(Map.of("longitude", 126.0), Map.of("longitude", 127.0, "latitude", 37.0)),
                List.of(Map.of("longitude", "not-a-number", "latitude", 37.0), POINTS.get(1)))) {
            bodies.add(mapper.writeValueAsString(Map.of("expectedRevision", 2, "imageId", image, "points", invalidPoints)));
        }
        for (String body : bodies) {
            mvc.perform(post(writePath(layer.id())).header(KEY_HEADER, KEY)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }
        assertThat(service.get(layer.id())).isEqualTo(new Response(layer.id(), 2, image, POINTS));
    }

    private Summary createLayer() {
        String name = "corners-" + UUID.randomUUID().toString().substring(0, 8);
        Summary layer = workspace.create(new CreateRequest(name, name, name, "1", 1));
        layerIds.add(layer.id()); buildingIds.add(layer.buildingNodeId());
        return layer;
    }

    private UUID upload(long layerId) {
        return workspace.uploadImage(layerId, workspace.snapshot(layerId).revision(),
                new MockMultipartFile("file", "plan.png", "image/png", new byte[]{1, 2, 3}), 2).id();
    }

    private static String readPath(long id) { return "/api/layers/" + id + "/floor-plan-corners"; }
    private static String writePath(long id) { return "/api/admin/layers/" + id + "/floor-plan-corners"; }
}
