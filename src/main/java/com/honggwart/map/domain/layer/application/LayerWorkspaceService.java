package com.honggwart.map.domain.layer.application;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.layer.dao.OverlayImageRepository;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.layer.domain.OverlayImage;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.node.domain.event.NodeDeletedEvent;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/** Transactional source of truth for the shared Overlayable/geojson.io workspace. */
@Service
public class LayerWorkspaceService {
    private static final double COORD_EPSILON_METERS = 0.02;
    private static final double SNAP_METERS = 1.0;
    private static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;

    private final MapLayerRepository layers;
    private final OverlayImageRepository images;
    private final NodeRepository nodes;
    private final EdgeRepository edges;
    private final ApplicationEventPublisher events;

    public LayerWorkspaceService(MapLayerRepository layers, OverlayImageRepository images,
                                 NodeRepository nodes, EdgeRepository edges,
                                 ApplicationEventPublisher events) {
        this.layers = layers; this.images = images; this.nodes = nodes; this.edges = edges; this.events = events;
    }

    @Transactional(readOnly = true)
    public List<Summary> list() {
        return layers.findAllByOrderByNameAsc().stream().map(this::summary).toList();
    }

    @Transactional
    public Summary create(CreateRequest request) {
        if (layers.findByNameIgnoreCase(request.name().trim()).isPresent())
            validation("이미 사용 중인 레이어 이름입니다: " + request.name());
        Node building = findOrCreateBuilding(request.buildingCode(), request.buildingName());
        if (layers.existsByBuildingNodeIdAndFloorIgnoreCase(building.getId(), request.floor().trim()))
            validation("해당 건물과 층의 레이어가 이미 존재합니다.");
        MapLayer layer = layers.saveAndFlush(MapLayer.builder()
                .name(request.name().trim()).buildingNode(building)
                .floor(request.floor().trim()).floorOrder(request.floorOrder()).revision(0).build());

        // Adopt pre-existing, unlayered children on this building/floor once.
        List<Node> adopted = nodes.findAllByParentNodeIdAndFloor(building.getId(), layer.getFloor()).stream()
                .filter(n -> n.getLayer() == null).toList();
        for (Node node : adopted) {
            node.setLayer(layer); node.setFloorOrder(layer.getFloorOrder());
            if (node.getEditorId() == null) node.setEditorId(UUID.randomUUID());
        }
        nodes.saveAll(adopted);
        Set<Long> adoptedIds = adopted.stream().map(Node::getId).collect(Collectors.toSet());
        for (Edge edge : edges.findAllWithNodes()) {
            if (edge.getLayer() == null && adoptedIds.contains(edge.getFromNode().getId())
                    && adoptedIds.contains(edge.getToNode().getId())) {
                edge.setLayer(layer); edge.setEditorId(UUID.randomUUID());
                edge.setEditorFeatureId(UUID.randomUUID()); edge.setEditorSegmentIndex(0);
                edges.save(edge);
            }
        }
        publish(adopted, List.of());
        return summary(layer);
    }

    @Transactional
    public Summary rename(long id, RenameRequest request) {
        MapLayer layer = lock(id, request.expectedRevision());
        layers.findByNameIgnoreCase(request.name().trim()).filter(other -> other.getId() != id)
                .ifPresent(other -> validation("이미 사용 중인 레이어 이름입니다."));
        layer.setName(request.name().trim()); bump(layer);
        return summary(layer);
    }

    @Transactional
    public Summary copy(long sourceId, CopyRequest request) {
        MapLayer source = lock(sourceId, request.expectedRevision());
        Summary targetSummary = create(new CreateRequest(request.name(), request.buildingCode(),
                request.buildingName(), request.floor(), request.floorOrder()));
        MapLayer target = layers.findById(targetSummary.id()).orElseThrow();
        Map<Long, Node> copied = new HashMap<>();
        List<Node> sourceNodes = nodes.findAllByLayerIdOrderById(sourceId);
        for (Node old : sourceNodes) {
            Node fresh = nodes.save(Node.builder().name(old.getName()).lat(old.getLat()).lng(old.getLng())
                    .floor(target.getFloor()).floorOrder(target.getFloorOrder()).parentNode(target.getBuildingNode())
                    .nodeType(old.getNodeType()).searchable(old.isSearchable()).roomNumber(old.getRoomNumber())
                    .properties(copyMap(old.getProperties())).layer(target).editorId(UUID.randomUUID()).build());
            copied.put(old.getId(), fresh);
        }
        for (Edge old : edges.findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(sourceId)) {
            Node from = copied.get(old.getFromNode().getId()), to = copied.get(old.getToNode().getId());
            if (from == null || to == null) continue;
            edges.save(Edge.builder().fromNode(from).toNode(to).weight(old.getWeight())
                    .edgeType(old.getEdgeType()).indoor(old.isIndoor()).bidirectional(old.isBidirectional())
                    .properties(copyMap(old.getProperties())).layer(target).editorId(UUID.randomUUID())
                    .editorFeatureId(old.getEditorFeatureId() == null ? UUID.randomUUID() : old.getEditorFeatureId())
                    .editorSegmentIndex(old.getEditorSegmentIndex()).build());
        }
        bump(target); publish(copied.values(), List.of());
        return summary(target);
    }

    @Transactional
    public void delete(long id, DeleteRequest request) {
        MapLayer layer = lock(id, request.expectedRevision());
        if (!layer.getName().equals(request.confirmationName())) validation("삭제 확인 이름이 일치하지 않습니다.");
        List<Node> owned = nodes.findAllByLayerIdOrderById(id);
        Set<Long> ownedIds = owned.stream().map(Node::getId).collect(Collectors.toSet());
        // Cross-layer connections are explicitly part of layer deletion.
        edges.deleteAll(edges.findAllWithNodes().stream().filter(e ->
                ownedIds.contains(e.getFromNode().getId()) || ownedIds.contains(e.getToNode().getId())).toList());
        images.deleteAllByLayerId(id);
        nodes.deleteAll(owned);
        layers.delete(layer);
        for (Long nodeId : ownedIds) events.publishEvent(new NodeDeletedEvent(nodeId));
        events.publishEvent(new GraphChangedEvent());
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(long id) { return snapshotOf(find(id)); }

    @Transactional
    @SuppressWarnings("unchecked")
    public Snapshot saveSnapshot(long id, SnapshotRequest request) {
        MapLayer layer = lock(id, request.expectedRevision());
        Map<String,Object> geojson = request.geojson();
        if (geojson == null || !"FeatureCollection".equals(geojson.get("type")))
            validation("GeoJSON type은 FeatureCollection이어야 합니다.");
        Object rawFeatures = geojson.get("features");
        if (!(rawFeatures instanceof List<?>)) validation("features 배열이 필요합니다.");
        List<?> featureList = (List<?>) rawFeatures;

        List<Node> oldNodes = nodes.findAllByLayerIdOrderById(id);
        Map<UUID,Node> byEditor = oldNodes.stream().filter(n -> n.getEditorId() != null)
                .collect(Collectors.toMap(Node::getEditorId, n -> n));
        Map<UUID,List<Coord>> candidates = new LinkedHashMap<>();
        Map<UUID,PointSpec> pointSpecs = new LinkedHashMap<>();
        List<LineSpec> lineSpecs = new ArrayList<>();

        for (Object item : featureList) {
            if (!(item instanceof Map<?,?>)) validation("feature가 객체가 아닙니다.");
            Map<String,Object> feature = (Map<String,Object>) item;
            if (!"Feature".equals(feature.get("type"))) validation("Feature만 저장할 수 있습니다.");
            Map<String,Object> geometry = map(feature.get("geometry"));
            String type = Objects.toString(geometry.get("type"), "");
            Map<String,Object> props = mapOrEmpty(feature.get("properties"));
            Map<String,Object> meta = mapOrEmpty(props.get("overlayable"));
            if ("Point".equals(type)) {
                Coord c = coord(geometry.get("coordinates"));
                UUID editorId = uuid(meta.get("editorId"), feature.get("id"));
                candidates.computeIfAbsent(editorId, key -> new ArrayList<>()).add(c);
                pointSpecs.put(editorId, new PointSpec(editorId, c, props));
            } else if ("LineString".equals(type)) {
                List<Coord> coords = coords(geometry.get("coordinates"));
                if (coords.size() < 2) validation("LineString은 점이 2개 이상이어야 합니다.");
                UUID featureId = uuid(meta.get("featureId"), feature.get("id"));
                List<UUID> editorIds = uuidList(meta.get("vertexNodeIds"));
                editorIds = reconcileVertexIds(editorIds, coords, byEditor);
                while (editorIds.size() < coords.size()) editorIds.add(null);
                for (int i = 0; i < coords.size(); i++) {
                    UUID nodeEditor = editorIds.get(i);
                    if (nodeEditor == null) nodeEditor = nearestEditor(coords.get(i), candidates, byEditor);
                    if (nodeEditor == null) nodeEditor = UUID.randomUUID();
                    editorIds.set(i, nodeEditor);
                    candidates.computeIfAbsent(nodeEditor, key -> new ArrayList<>()).add(coords.get(i));
                }
                lineSpecs.add(new LineSpec(featureId, List.copyOf(editorIds), coords, props));
            } else validation("Point와 LineString만 저장할 수 있습니다: " + type);
        }

        Map<UUID,Coord> resolved = resolveCoordinates(candidates, byEditor);
        Set<UUID> referenced = new LinkedHashSet<>(candidates.keySet());
        Set<UUID> lineVertices = lineSpecs.stream().flatMap(line -> line.editorIds.stream()).collect(Collectors.toSet());
        for (UUID editorId : lineVertices) {
            if (byEditor.containsKey(editorId) && !pointSpecs.containsKey(editorId))
                validation("LineString이 참조하는 Point는 먼저 선에서 분리해야 삭제할 수 있습니다: " + editorId);
        }
        Map<UUID,Node> current = new LinkedHashMap<>();
        for (UUID editorId : referenced) {
            Node node = byEditor.get(editorId);
            PointSpec point = pointSpecs.get(editorId);
            if (node == null) {
                node = Node.builder().lat(resolved.get(editorId).lat).lng(resolved.get(editorId).lng)
                        .floor(layer.getFloor()).floorOrder(layer.getFloorOrder()).parentNode(layer.getBuildingNode())
                        .nodeType(point == null ? NodeType.WAYPOINT : nodeType(point.props))
                        .searchable(point != null && bool(point.props.get("searchable")))
                        .name(point == null ? null : string(point.props.get("name")))
                        .roomNumber(point == null ? null : string(point.props.get("roomNumber")))
                        .properties(point == null ? new LinkedHashMap<>() : domainProperties(point.props))
                        .layer(layer).editorId(editorId).build();
            } else {
                Coord c = resolved.get(editorId); node.setLat(c.lat); node.setLng(c.lng);
                node.setFloor(layer.getFloor()); node.setFloorOrder(layer.getFloorOrder());
                if (point != null) {
                    node.setName(string(point.props.get("name"))); node.setRoomNumber(string(point.props.get("roomNumber")));
                    node.setNodeType(nodeType(point.props)); node.setSearchable(bool(point.props.get("searchable")));
                    node.setProperties(domainProperties(point.props));
                }
            }
            validateSearchable(node); current.put(editorId, nodes.save(node));
        }

        List<Node> removed = oldNodes.stream().filter(n -> n.getEditorId() == null || !referenced.contains(n.getEditorId())).toList();
        edges.deleteAllByLayerId(id);
        edges.flush();
        for (Node node : removed) {
            boolean external = edges.findAllByFromNodeId(node.getId()).stream().anyMatch(e -> e.getLayer() == null || e.getLayer().getId() != id)
                    || edges.findAllByToNodeId(node.getId()).stream().anyMatch(e -> e.getLayer() == null || e.getLayer().getId() != id);
            if (external) validation("다른 레이어 연결에서 사용하는 Point는 먼저 연결을 삭제해야 합니다: " + node.getEditorId());
        }
        nodes.deleteAll(removed);

        for (LineSpec line : lineSpecs) {
            EdgeType edgeType = edgeType(line.props);
            boolean indoor = !Boolean.FALSE.equals(line.props.get("indoor"));
            boolean bidirectional = !Boolean.FALSE.equals(line.props.get("bidirectional"));
            Map<String,Object> edgeProps = domainProperties(line.props);
            for (int i = 0; i < line.editorIds.size() - 1; i++) {
                Node from = current.get(line.editorIds.get(i)), to = current.get(line.editorIds.get(i + 1));
                edges.save(Edge.builder().fromNode(from).toNode(to).weight(distance(from, to))
                        .edgeType(edgeType).indoor(indoor).bidirectional(bidirectional)
                        .properties(copyMap(edgeProps)).layer(layer).editorId(UUID.randomUUID())
                        .editorFeatureId(line.featureId).editorSegmentIndex(i).build());
            }
        }
        applyImageTransforms(layer, request.images());
        bump(layer); publish(current.values(), removed);
        edges.flush(); nodes.flush(); layers.flush();
        return snapshotOf(layer);
    }

    @Transactional
    public ImageMeta uploadImage(long layerId, long expectedRevision, MultipartFile file) {
        MapLayer layer = lock(layerId, expectedRevision);
        try {
            if (file.isEmpty() || file.getSize() > MAX_IMAGE_BYTES) validation("이미지는 1 byte 이상 10 MB 이하여야 합니다.");
            String type = Optional.ofNullable(file.getContentType()).orElse("application/octet-stream");
            if (!type.startsWith("image/")) validation("이미지 파일만 업로드할 수 있습니다.");
            byte[] content = file.getBytes();
            OverlayImage image = images.save(OverlayImage.builder().id(UUID.randomUUID()).layer(layer)
                    .name(Optional.ofNullable(file.getOriginalFilename()).orElse("image"))
                    .contentType(type).content(content).contentHash(sha256(content)).sizeBytes(content.length)
                    .opacity(1).scale(1).rotation(0).x(0).y(0).naturalWidth(0).naturalHeight(0).build());
            bump(layer); return imageMeta(image);
        } catch (CustomException e) { throw e; }
        catch (Exception e) { throw new IllegalStateException("이미지를 읽지 못했습니다.", e); }
    }

    @Transactional(readOnly = true)
    public OverlayImage image(long layerId, UUID imageId) {
        OverlayImage image = images.findById(imageId).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
        if (image.getLayer().getId() != layerId) throw new CustomException(ErrorCode.LAYER_NOT_FOUND);
        return image;
    }

    @Transactional
    public void deleteImage(long layerId, UUID imageId, long expectedRevision) {
        MapLayer layer = lock(layerId, expectedRevision);
        OverlayImage image = image(layerId, imageId); images.delete(image); bump(layer);
    }

    @Transactional
    public long createVerticalConnection(VerticalConnectionRequest request) {
        Node from = nodes.findById(request.sourceNodeId()).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
        Node to = nodes.findById(request.targetNodeId()).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
        if (from.getLayer() == null || to.getLayer() == null || from.getLayer().getId().equals(to.getLayer().getId()))
            validation("서로 다른 두 레이어의 노드를 선택해야 합니다.");
        long sourceLayerId = from.getLayer().getId(), targetLayerId = to.getLayer().getId();
        MapLayer first, second;
        if (sourceLayerId < targetLayerId) {
            first = lock(sourceLayerId, request.sourceExpectedRevision());
            second = lock(targetLayerId, request.targetExpectedRevision());
        } else {
            first = lock(targetLayerId, request.targetExpectedRevision());
            second = lock(sourceLayerId, request.sourceExpectedRevision());
        }
        MapLayer a = sourceLayerId < targetLayerId ? first : second;
        MapLayer b = sourceLayerId < targetLayerId ? second : first;
        if (!a.getBuildingNode().getId().equals(b.getBuildingNode().getId())) validation("같은 건물의 층만 연결할 수 있습니다.");
        from.setNodeType(NodeType.VERTICAL_LINK); to.setNodeType(NodeType.VERTICAL_LINK);
        EdgeType type;
        try { type = EdgeType.valueOf(request.transport().toUpperCase(Locale.ROOT)); }
        catch (Exception e) { validation("transport는 STAIR 또는 ELEVATOR여야 합니다."); return -1; }
        if (type != EdgeType.STAIR && type != EdgeType.ELEVATOR) validation("transport는 STAIR 또는 ELEVATOR여야 합니다.");
        Edge edge = edges.save(Edge.builder().fromNode(from).toNode(to).weight(request.weight()).edgeType(type)
                .indoor(true).bidirectional(request.bidirectional()).properties(new LinkedHashMap<>()).build());
        bump(a); bump(b); publish(List.of(from,to), List.of()); return edge.getId();
    }

    private Node findOrCreateBuilding(String code, String name) {
        Optional<Node> found = nodes.findSymbolicBuilding(code.trim());
        if (found.isEmpty()) found = nodes.findFirstByNodeTypeAndNameIgnoreCase(NodeType.SYMBOLIC, name.trim());
        if (found.isPresent()) return found.get();
        Map<String,Object> props = new LinkedHashMap<>(); props.put("buildingCode", code.trim());
        Node node = nodes.save(Node.builder().name(name.trim()).lat(0).lng(0).floor("0").floorOrder(0)
                .nodeType(NodeType.SYMBOLIC).searchable(true).properties(props).build());
        events.publishEvent(new NodePersistedEvent(node.getId())); return node;
    }

    private Snapshot snapshotOf(MapLayer layer) {
        List<Node> layerNodes = nodes.findAllByLayerIdOrderById(layer.getId());
        Map<Long,Node> byId = layerNodes.stream().collect(Collectors.toMap(Node::getId, n -> n));
        List<Map<String,Object>> features = new ArrayList<>();
        for (Node node : layerNodes) features.add(pointFeature(node));
        Map<UUID,List<Edge>> grouped = edges.findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(layer.getId()).stream()
                .collect(Collectors.groupingBy(e -> Optional.ofNullable(e.getEditorFeatureId()).orElse(e.getEditorId()),
                        LinkedHashMap::new, Collectors.toList()));
        for (var entry : grouped.entrySet()) features.add(lineFeature(entry.getKey(), entry.getValue(), byId));
        Map<String,Object> collection = new LinkedHashMap<>();
        collection.put("type", "FeatureCollection"); collection.put("features", features);
        return new Snapshot(layer.getId(), layer.getRevision(), collection,
                images.findAllByLayerIdOrderByCreatedAtAsc(layer.getId()).stream().map(this::imageMeta).toList());
    }

    private Map<String,Object> pointFeature(Node node) {
        Map<String,Object> meta = new LinkedHashMap<>();
        meta.put("kind", "node"); meta.put("nodeId", node.getId()); meta.put("editorId", node.getEditorId().toString());
        Map<String,Object> props = new LinkedHashMap<>();
        props.put("overlayable", meta); props.put("name", node.getName()); props.put("nodeType", node.getNodeType().name());
        props.put("searchable", node.isSearchable()); props.put("roomNumber", node.getRoomNumber());
        props.put("data", copyMap(node.getProperties()));
        return feature(node.getEditorId().toString(), "Point", new ArrayList<>(List.of(node.getLng(), node.getLat())), props);
    }

    private Map<String,Object> lineFeature(UUID featureId, List<Edge> chain, Map<Long,Node> byId) {
        chain.sort(Comparator.comparing(e -> Optional.ofNullable(e.getEditorSegmentIndex()).orElse(0)));
        List<Node> ordered = new ArrayList<>();
        if (!chain.isEmpty()) {
            ordered.add(chain.getFirst().getFromNode());
            for (Edge e : chain) ordered.add(e.getToNode());
        }
        Map<String,Object> meta = new LinkedHashMap<>(); meta.put("kind", "edge-chain"); meta.put("featureId", featureId.toString());
        meta.put("vertexNodeIds", ordered.stream().map(n -> n.getEditorId().toString()).toList());
        meta.put("segmentEdgeIds", chain.stream().map(Edge::getId).toList());
        Edge exemplar = chain.getFirst();
        Map<String,Object> props = new LinkedHashMap<>(); props.put("overlayable", meta);
        props.put("edgeType", exemplar.getEdgeType().name()); props.put("indoor", exemplar.isIndoor());
        props.put("bidirectional", exemplar.isBidirectional()); props.put("data", copyMap(exemplar.getProperties()));
        List<List<Double>> coords = ordered.stream().map(n -> new ArrayList<>(List.of(n.getLng(), n.getLat())))
                .collect(Collectors.toCollection(ArrayList::new));
        return feature(featureId.toString(), "LineString", coords, props);
    }

    private Map<String,Object> feature(String id, String geometryType, Object coordinates, Map<String,Object> props) {
        Map<String,Object> geometry = new LinkedHashMap<>(); geometry.put("type", geometryType); geometry.put("coordinates", coordinates);
        Map<String,Object> f = new LinkedHashMap<>(); f.put("type", "Feature"); f.put("id", id); f.put("properties", props); f.put("geometry", geometry); return f;
    }

    private Map<UUID,Coord> resolveCoordinates(Map<UUID,List<Coord>> candidates, Map<UUID,Node> existing) {
        Map<UUID,Coord> out = new LinkedHashMap<>();
        for (var entry : candidates.entrySet()) {
            Node old = existing.get(entry.getKey()); Coord baseline = old == null ? null : new Coord(old.getLng(), old.getLat());
            List<Coord> changed = baseline == null ? entry.getValue() : entry.getValue().stream()
                    .filter(c -> meters(c, baseline) > COORD_EPSILON_METERS).toList();
            List<Coord> decisive = changed.isEmpty() ? (baseline == null ? entry.getValue() : List.of(baseline)) : changed;
            Coord first = decisive.getFirst();
            if (decisive.stream().anyMatch(c -> meters(c, first) > COORD_EPSILON_METERS))
                validation("Point와 LineString 정점의 이동 위치가 서로 다릅니다: " + entry.getKey());
            out.put(entry.getKey(), first);
        }
        return out;
    }

    private List<UUID> reconcileVertexIds(List<UUID> old, List<Coord> fresh, Map<UUID,Node> existing) {
        List<UUID> result = new ArrayList<>(old);
        if (old.size() == fresh.size()) return result;
        if (old.size() + 1 == fresh.size()) {
            int best = 0; double score = Double.MAX_VALUE;
            for (int inserted = 0; inserted < fresh.size(); inserted++) {
                double s = 0; int oi = 0;
                for (int ni = 0; ni < fresh.size(); ni++) if (ni != inserted && oi < old.size()) {
                    Node n = existing.get(old.get(oi++)); if (n != null) s += Math.min(1000, meters(fresh.get(ni), new Coord(n.getLng(), n.getLat())));
                }
                if (s < score) { score = s; best = inserted; }
            }
            result.add(best, null); return result;
        }
        if (old.size() == fresh.size() + 1) {
            int best = 0; double score = Double.MAX_VALUE;
            for (int removed = 0; removed < old.size(); removed++) {
                double s = 0; int ni = 0;
                for (int oi = 0; oi < old.size(); oi++) if (oi != removed && ni < fresh.size()) {
                    Node n = existing.get(old.get(oi)); if (n != null) s += Math.min(1000, meters(fresh.get(ni++), new Coord(n.getLng(), n.getLat())));
                }
                if (s < score) { score = s; best = removed; }
            }
            result.remove(best); return result;
        }
        return new ArrayList<>();
    }

    private UUID nearestEditor(Coord c, Map<UUID,List<Coord>> candidates, Map<UUID,Node> existing) {
        UUID best = null; double distance = SNAP_METERS;
        for (var e : candidates.entrySet()) for (Coord candidate : e.getValue()) {
            double d = meters(c, candidate); if (d <= distance) { distance = d; best = e.getKey(); }
        }
        for (var e : existing.entrySet()) {
            double d = meters(c, new Coord(e.getValue().getLng(), e.getValue().getLat()));
            if (d <= distance) { distance = d; best = e.getKey(); }
        }
        return best;
    }

    private void applyImageTransforms(MapLayer layer, List<ImageTransform> transforms) {
        if (transforms == null) return;
        Map<UUID,OverlayImage> owned = images.findAllByLayerIdOrderByCreatedAtAsc(layer.getId()).stream()
                .collect(Collectors.toMap(OverlayImage::getId, image -> image));
        for (ImageTransform t : transforms) {
            OverlayImage image = owned.get(t.id()); if (image == null) validation("레이어에 없는 이미지입니다: " + t.id());
            image.setOpacity(Math.clamp(t.opacity(), 0, 1)); image.setScale(t.scale()); image.setRotation(t.rotation());
            image.setX(t.x()); image.setY(t.y()); image.setNaturalWidth(t.naturalWidth()); image.setNaturalHeight(t.naturalHeight());
            image.setGeo(t.geo() == null ? new LinkedHashMap<>() : t.geo());
        }
    }

    private MapLayer lock(long id, long expected) {
        MapLayer layer = layers.findLockedById(id).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
        if (layer.getRevision() != expected) throw new CustomException(ErrorCode.LAYER_CONFLICT,
                "expectedRevision=%d, currentRevision=%d".formatted(expected, layer.getRevision()));
        return layer;
    }
    private MapLayer find(long id) { return layers.findById(id).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND)); }
    private void bump(MapLayer l) { l.setRevision(l.getRevision() + 1); }
    private Summary summary(MapLayer l) {
        Object code = l.getBuildingNode().getProperties().get("buildingCode");
        return new Summary(l.getId(), l.getName(), l.getBuildingNode().getId(),
                code == null ? l.getBuildingNode().getName() : code.toString(), l.getBuildingNode().getName(),
                l.getFloor(), l.getFloorOrder(), l.getRevision(), l.getUpdatedAt());
    }
    private ImageMeta imageMeta(OverlayImage i) { return new ImageMeta(i.getId(), i.getName(), i.getContentType(), i.getSizeBytes(), i.getContentHash(),
            "/api/admin/layers/%d/images/%s/content".formatted(i.getLayer().getId(), i.getId()), i.getOpacity(), i.getScale(), i.getRotation(),
            i.getX(), i.getY(), i.getNaturalWidth(), i.getNaturalHeight(), i.getGeo()); }
    private void publish(Collection<Node> changed, Collection<Node> removed) {
        changed.forEach(n -> events.publishEvent(new NodePersistedEvent(n.getId())));
        removed.forEach(n -> events.publishEvent(new NodeDeletedEvent(n.getId())));
        events.publishEvent(new GraphChangedEvent());
    }
    private void validateSearchable(Node n) { if (n.isSearchable() && (n.getName() == null || n.getName().isBlank())) validation("검색 가능 Point에는 이름이 필요합니다."); }
    private static void validation(String msg) { throw new CustomException(ErrorCode.LAYER_VALIDATION, msg); }
    private static NodeType nodeType(Map<String,Object> p) { try { return NodeType.valueOf(Objects.toString(p.getOrDefault("nodeType", "WAYPOINT")).toUpperCase(Locale.ROOT)); } catch(Exception e) { validation("올바르지 않은 nodeType입니다."); return NodeType.WAYPOINT; } }
    private static EdgeType edgeType(Map<String,Object> p) { try { return EdgeType.valueOf(Objects.toString(p.getOrDefault("edgeType", "CORRIDOR")).toUpperCase(Locale.ROOT)); } catch(Exception e) { validation("올바르지 않은 edgeType입니다."); return EdgeType.CORRIDOR; } }
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object o) { if (!(o instanceof Map<?,?> m)) { validation("객체가 필요합니다."); } return (Map<String,Object>) o; }
    @SuppressWarnings("unchecked") private static Map<String,Object> mapOrEmpty(Object o) { return o instanceof Map<?,?> ? (Map<String,Object>)o : new LinkedHashMap<>(); }
    private static String string(Object o) { if (o == null) return null; String s=o.toString().trim(); return s.isEmpty()?null:s; }
    private static boolean bool(Object o) { return Boolean.TRUE.equals(o) || "true".equalsIgnoreCase(Objects.toString(o,"")); }
    private static UUID uuid(Object preferred, Object fallback) { for (Object value : List.of(preferred == null ? "" : preferred, fallback == null ? "" : fallback)) try { return UUID.fromString(value.toString()); } catch(Exception ignored) {} return UUID.randomUUID(); }
    private static List<UUID> uuidList(Object raw) { if (!(raw instanceof List<?> list)) return new ArrayList<>(); List<UUID> out=new ArrayList<>(); for(Object x:list) try { out.add(UUID.fromString(x.toString())); } catch(Exception e) { out.add(null); } return out; }
    private static Coord coord(Object raw) { if (!(raw instanceof List<?> a) || a.size()<2 || !(a.get(0) instanceof Number x) || !(a.get(1) instanceof Number y)) { validation("좌표는 [lng, lat] 숫자 배열이어야 합니다."); } List<?> a=(List<?>)raw; return new Coord(((Number)a.get(0)).doubleValue(), ((Number)a.get(1)).doubleValue()); }
    private static List<Coord> coords(Object raw) { if (!(raw instanceof List<?> list)) { validation("coordinates 배열이 필요합니다."); } List<Coord> out=new ArrayList<>(); for(Object x:(List<?>)raw) out.add(coord(x)); return out; }
    private static Map<String,Object> domainProperties(Map<String,Object> p) { Object data=p.get("data"); return data instanceof Map<?,?> ? copyMap(map(data)) : new LinkedHashMap<>(); }
    private static Map<String,Object> copyMap(Map<String,Object> source) { return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source); }
    private static double distance(Node a, Node b) { return meters(new Coord(a.getLng(),a.getLat()),new Coord(b.getLng(),b.getLat())); }
    private static double meters(Coord a, Coord b) { double lat=Math.toRadians((a.lat+b.lat)/2); double dx=Math.toRadians(a.lng-b.lng)*Math.cos(lat); double dy=Math.toRadians(a.lat-b.lat); return 6371000*Math.hypot(dx,dy); }
    private static String sha256(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch(Exception e) { return Base64.getEncoder().encodeToString(bytes).substring(0, 32); } }
    private record Coord(double lng,double lat) {}
    private record PointSpec(UUID editorId, Coord coord, Map<String,Object> props) {}
    private record LineSpec(UUID featureId, List<UUID> editorIds, List<Coord> coords, Map<String,Object> props) {}
}
