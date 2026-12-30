package com.honggwart.map.domain.layer.application;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.multipart.MultipartFile;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.LockModeType;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.graph.domain.WeightMode;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.domain.MapLayerLocation;
import com.honggwart.map.domain.layer.dao.MapLayerLocationRepository;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.layer.dao.OverlayImageRepository;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.layer.domain.OverlayImage;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.node.domain.event.NodeDeletedEvent;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.ChangeSet;
import com.honggwart.map.domain.place.domain.PlaceView;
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
    private final MapLayerLocationRepository locations;
    private final OverlayImageRepository images;
    private final NodeRepository nodes;
    private final EdgeRepository edges;
    private final ApplicationEventPublisher events;
    private final PlaceCommands places;
    private final PlaceCatalog placeCatalog;
    @PersistenceContext private EntityManager entityManager;

    public LayerWorkspaceService(MapLayerRepository layers, MapLayerLocationRepository locations, OverlayImageRepository images,
                                 NodeRepository nodes, EdgeRepository edges,
                                 ApplicationEventPublisher events, PlaceCommands places, PlaceCatalog placeCatalog) {
        this.layers = layers; this.locations = locations; this.images = images; this.nodes = nodes; this.edges = edges; this.events = events;
        this.places = places; this.placeCatalog = placeCatalog;
    }

    @Transactional(readOnly = true)
    public List<Summary> list() { return list(2); }

    @Transactional(readOnly = true)
    public List<Summary> list(Integer protocolVersion) {
        return layers.findAllByOrderByNameAsc().stream()
                .filter(layer -> isV2(protocolVersion) || !requiresV2(layer)).map(this::summary).toList();
    }

    @Transactional
    public Summary create(CreateRequest request) {
        if (layers.findByNameIgnoreCase(request.name().trim()).isPresent())
            validation("이미 사용 중인 레이어 이름입니다: " + request.name());
        LayerKind kind = request.kind() == null ? LayerKind.FLOOR_PLAN : request.kind();
        MapLayer.MapLayerBuilder builder = MapLayer.builder().name(request.name().trim()).kind(kind).revision(0);
        List<LocationInput> requested = new ArrayList<>();
        if (kind == LayerKind.FLOOR_PLAN) {
            validateLocationInput(new LocationInput(request.buildingCode(), request.buildingName(), request.floor(), request.floorOrder()));
            Node building = findOrCreateBuilding(request.buildingCode(), request.buildingName());
            if (layers.existsByBuildingNodeIdAndFloorIgnoreCase(building.getId(), request.floor().trim()))
                validation("해당 건물과 층의 레이어가 이미 존재합니다.");
            builder.buildingNode(building).floor(request.floor().trim()).floorOrder(request.floorOrder());
            builder.defaultLocation(locationMap(new NodeLocation(building.getId(), request.floor().trim(), request.floorOrder())));
            requested.add(new LocationInput(request.buildingCode(), request.buildingName(), request.floor(), request.floorOrder()));
            if (request.locations() != null) requested.addAll(request.locations());
        } else {
            if (request.locations() != null && !request.locations().isEmpty()) validation("공용 경로에는 건물 소속 목록을 등록하지 않습니다.");
            builder.defaultLocation(locationMap(sharedLocation()));
        }
        MapLayer layer = layers.saveAndFlush(builder.build());
        registerLocations(layer, requested);
        if (kind == LayerKind.FLOOR_PLAN) {
            MapLayerLocation primary = locations.findAllByLayerIdOrderById(layer.getId()).stream()
                    .filter(l -> l.getBuildingNode().getId().equals(layer.getBuildingNode().getId())
                            && l.getFloor().equalsIgnoreCase(layer.getFloor())).findFirst().orElseThrow();
            layer.setFloor(primary.getFloor()); layer.setDefaultLocation(locationMap(nodeLocation(primary)));
        }
        // Adoption is an explicit, previewable operation; creating an editing
        // workspace must never take ownership of unrelated existing graph data.
        return summary(layer);
    }

    @Transactional
    public Summary updateLocations(long id, LocationsRequest request) {
        MapLayer layer = lock(id, request.expectedRevision());
        if (layer.getKind() != LayerKind.FLOOR_PLAN) validation("공용 경로의 소속 목록은 비어 있어야 합니다.");
        if (request.locations() == null || request.locations().isEmpty()) validation("도면에는 소속이 하나 이상 필요합니다.");
        List<MapLayerLocation> old = locations.findAllByLayerIdOrderById(id);
        List<MapLayerLocation> next = resolveLocations(layer, request.locations());
        Set<NodeLocation> allowed = next.stream().map(this::nodeLocation).collect(Collectors.toSet());
        if (!allowed.contains(defaultLocation(layer))) validation("현재 기본 소속은 제거할 수 없습니다.");
        for (Node node : nodes.findAllByLayerIdOrderById(id))
            if (!allowed.contains(nodeLocation(node))) validation("노드가 사용하는 소속은 제거할 수 없습니다.");
        Set<NodeLocation> retained = new HashSet<>();
        for (MapLayerLocation existing : old) {
            if (allowed.contains(nodeLocation(existing))) retained.add(nodeLocation(existing));
            else locations.delete(existing);
        }
        locations.flush();
        for (MapLayerLocation candidate : next) if (retained.add(nodeLocation(candidate))) locations.save(candidate);
        locations.flush(); bump(layer); return summary(layer);
    }

    @Transactional
    public Summary rename(long id, RenameRequest request) {
        MapLayer layer = lock(id, request.expectedRevision());
        requireProtocol(layer, request.protocolVersion());
        layers.findByNameIgnoreCase(request.name().trim()).filter(other -> other.getId() != id)
                .ifPresent(other -> validation("이미 사용 중인 레이어 이름입니다."));
        layer.setName(request.name().trim()); bump(layer);
        return summary(layer);
    }

    @Transactional
    public Summary copy(long sourceId, CopyRequest request) {
        MapLayer source = lock(sourceId, request.expectedRevision());
        requireProtocol(source, request.protocolVersion());
        if (requiresV2(source)) validation("복합 도면과 공용 경로는 복사할 수 없습니다. 새 작업 화면을 생성하세요.");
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
                    .edgeType(old.getEdgeType()).weightMode(old.getWeightMode()).indoor(old.isIndoor()).bidirectional(old.isBidirectional())
                    .properties(copyMap(old.getProperties())).layer(target).editorId(UUID.randomUUID())
                    .editorFeatureId(old.getEditorFeatureId() == null ? UUID.randomUUID() : old.getEditorFeatureId())
                    .editorSegmentIndex(old.getEditorSegmentIndex()).build());
        }
        entityManager.flush();
        Map<Long,Long> copies = new LinkedHashMap<>();
        copied.forEach((oldId, fresh) -> copies.put(oldId, fresh.getId()));
        places.copyPlaces(copies);
        places.nodesSaved(copied.values().stream().map(Node::getId).toList());
        bump(target); publish(copied.values(), List.of());
        return summary(target);
    }

    @Transactional
    public void delete(long id, DeleteRequest request) {
        requirePlaceProtocol(request.protocolVersion(), request.placeChanges());
        Map<Long,MapLayer> owners = lockPlaceOwners(id, request.expectedRevision(),
                request.placeChanges(), request.referenceRevisions());
        MapLayer layer = owners.get(id);
        requireProtocol(layer, request.protocolVersion());
        if (!layer.getName().equals(request.confirmationName())) validation("삭제 확인 이름이 일치하지 않습니다.");
        List<Node> owned = nodes.findAllByLayerIdOrderById(id);
        Set<Long> ownedIds = owned.stream().map(Node::getId).collect(Collectors.toSet());
        if (!ownedIds.isEmpty() && !edges.findForeignIncidentWithNodes(id, ownedIds).isEmpty())
            validation("다른 작업 화면에서 연결 중인 노드가 있습니다. 연결을 먼저 삭제하세요.");
        entityManager.flush();
        if (hasPlaceChanges(request.placeChanges())) places.apply(request.placeChanges(), Map.of());
        places.beforeDelete(ownedIds);
        edges.deleteAllByLayerId(id); edges.flush();
        images.deleteAllByLayerId(id);
        nodes.deleteAll(owned); locations.deleteAllByLayerId(id);
        layers.delete(layer);
        owners.forEach((ownerId, owner) -> { if (ownerId != id) bump(owner); });
        for (Long nodeId : ownedIds) events.publishEvent(new NodeDeletedEvent(nodeId));
        events.publishEvent(new GraphChangedEvent());
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(long id) { return snapshot(id, 2); }

    @Transactional(readOnly = true)
    public Snapshot snapshot(long id, Integer protocolVersion) {
        MapLayer layer = find(id); requireProtocol(layer, protocolVersion); return snapshotOf(layer, protocolVersion);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Revision revision(long id, Integer protocolVersion) {
        MapLayer layer = find(id); requireProtocol(layer, protocolVersion);
        // Protocol 3 also depends on logical places shared across layers. Keep
        // that established dependency contract until it has a scalar query too.
        if (isV3(protocolVersion)) {
            Snapshot snapshot = snapshotOf(layer, protocolVersion);
            return new Revision(id, snapshot.revision(), snapshot.referenceRevisions(), 3);
        }
        Map<Long,Long> references = new LinkedHashMap<>();
        for (Object[] row : layers.findReferenceRevisions(id)) references.put((Long)row[0], (Long)row[1]);
        return new Revision(id, layer.getRevision(), references, 2);
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Snapshot saveSnapshot(long id, SnapshotRequest request) {
        requirePlaceProtocol(request.protocolVersion(), request.placeChanges());
        // Discover dependencies before taking locks; recheck ownership after the
        // sorted owner/node locks to make transfers race safely with editing.
        Map<String,Object> geojson = request.geojson();
        if (geojson == null || !"FeatureCollection".equals(geojson.get("type"))) validation("GeoJSON type은 FeatureCollection이어야 합니다.");
        if (!(geojson.get("features") instanceof List<?>)) validation("features 배열이 필요합니다.");
        List<?> featureList = (List<?>)geojson.get("features");
        Map<Long,Long> expected = request.referenceRevisions() == null ? Map.of() : request.referenceRevisions();
        Set<Long> dependencyIds = new TreeSet<>(); dependencyIds.add(id);
        Set<Long> placeOwners = hasPlaceChanges(request.placeChanges())
                ? new TreeSet<>(places.affectedLayerIds(request.placeChanges())) : Set.of();
        dependencyIds.addAll(placeOwners);
        // Include existing outbound references even when the submitted snapshot
        // removes their edges; removing a reference is still a graph mutation.
        for (Object[] owners : edges.findEndpointOwnersByLayerId(id))
            for (Object owner : owners) if (owner != null) dependencyIds.add((Long)owner);
        Set<Long> foreignNodeIds = referencedNodeIds(featureList);
        for (Long nodeId : foreignNodeIds) {
            Node n = nodes.findById(nodeId).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
            if (n.getLayer() == null || n.getLayer().getId() == id) validation("외부 참조에는 다른 작업 화면의 노드를 사용하세요.");
            dependencyIds.add(n.getLayer().getId());
        }
        List<Node> initiallyOwned = nodes.findAllByLayerIdOrderById(id);
        Set<Long> initiallyOwnedIds = initiallyOwned.stream().map(Node::getId).collect(Collectors.toSet());
        Set<Long> incidentEndpointIds = new TreeSet<>();
        if (!initiallyOwnedIds.isEmpty()) for (Object[] ownership : edges.findIncidentOwnership(initiallyOwnedIds)) {
            if (ownership[1] != null) dependencyIds.add((Long)ownership[1]);
            incidentEndpointIds.add((Long)ownership[2]); incidentEndpointIds.add((Long)ownership[3]);
        }
        Map<Long,MapLayer> locked = new LinkedHashMap<>();
        for (Long dependencyId : dependencyIds) {
            MapLayer owner = layers.findLockedById(dependencyId).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
            entityManager.refresh(owner, LockModeType.PESSIMISTIC_WRITE);
            if (dependencyId == id && owner.getRevision() != request.expectedRevision()) conflict();
            if (dependencyId != id && isV2(request.protocolVersion())
                    && (expected.get(dependencyId) == null || owner.getRevision() != expected.get(dependencyId))) conflict();
            locked.put(dependencyId, owner);
        }
        MapLayer layer = locked.get(id); requireProtocol(layer, request.protocolVersion());
        Map<Long,Node> foreign = new LinkedHashMap<>();
        Set<Long> nodeLocks = new TreeSet<>(initiallyOwnedIds); nodeLocks.addAll(foreignNodeIds); nodeLocks.addAll(incidentEndpointIds);
        if (hasPlaceChanges(request.placeChanges())) nodeLocks.addAll(places.changedNodeIds(request.placeChanges(), Map.of()));
        for (Long nodeId : nodeLocks) {
            Node lockedNode = nodes.findLockedById(nodeId).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
            entityManager.refresh(lockedNode, LockModeType.PESSIMISTIC_WRITE);
        }
        if (hasPlaceChanges(request.placeChanges())) {
            Set<Long> currentPlaceOwners = places.affectedLayerIds(request.placeChanges());
            if (!locked.keySet().containsAll(currentPlaceOwners)) conflict();
            placeOwners.addAll(currentPlaceOwners);
        }
        for (Long nodeId : foreignNodeIds) {
            Node node = nodes.findById(nodeId).orElseThrow();
            if (node.getLayer() == null || node.getLayer().getId() == id || !locked.containsKey(node.getLayer().getId())) conflict();
            Long referenceRevision = expected.get(node.getLayer().getId());
            if (referenceRevision == null || referenceRevision != node.getLayer().getRevision()) conflict();
            if (node.getNodeType() == NodeType.SYMBOLIC) validation("상징 건물 노드는 경로 끝점으로 사용할 수 없습니다.");
            foreign.put(nodeId, node);
        }
        List<Node> oldNodes = nodes.findAllByLayerIdOrderById(id);
        if (!oldNodes.stream().map(Node::getId).collect(Collectors.toSet()).equals(initiallyOwnedIds)) conflict();
        List<Edge> oldEdges = edges.findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(id);
        oldEdges.forEach(edge -> entityManager.refresh(edge));
        Map<UUID,Node> byEditor = oldNodes.stream().filter(n -> n.getEditorId() != null).collect(Collectors.toMap(Node::getEditorId, n -> n));
        Set<Long> explicitlyChangedNodes = explicitPlaceNodeIds(request.placeChanges());
        Set<UUID> explicitlyChangedEditors = explicitPlaceEditors(request.placeChanges());
        NodeLocation selectedDefault = request.defaultLocation() == null ? defaultLocation(layer) : checkedLocation(layer, request.defaultLocation());
        if (!isV2(request.protocolVersion()) && request.defaultLocation() != null && !selectedDefault.equals(defaultLocation(layer)))
            validation("소속 편집에는 protocolVersion=2가 필요합니다.");
        Map<UUID,List<Coord>> candidates = new LinkedHashMap<>();
        Map<UUID,PointSpec> pointSpecs = new LinkedHashMap<>();
        Map<UUID,NodeLocation> nodeLocations = new LinkedHashMap<>();
        List<LineSpec> lineSpecs = new ArrayList<>();
        Set<UUID> featureIds = new HashSet<>();
        // Parse points first, so snapping and location assignment do not depend
        // on the order geojson.io serializes its features.
        for (Object item : featureList) {
            Map<String,Object> feature = map(item);
            if (!"Feature".equals(feature.get("type"))) validation("Feature만 저장할 수 있습니다.");
            Map<String,Object> geometry = map(feature.get("geometry"));
            String type = Objects.toString(geometry.get("type"), "");
            if (!"Point".equals(type) && !"LineString".equals(type)) validation("Point와 LineString만 저장할 수 있습니다.");
            if (!"Point".equals(type)) continue;
            Map<String,Object> props = mapOrEmpty(feature.get("properties")), meta = mapOrEmpty(props.get("overlayable"));
            if ("node-reference".equals(meta.get("kind"))) validation("외부 참조 Point는 편집 GeoJSON에 포함할 수 없습니다.");
            UUID editorId = uuid(meta.get("editorId"), feature.get("id"));
            if (!featureIds.add(editorId)) validation("중복된 feature ID입니다.");
            Node old = byEditor.get(editorId);
            if (meta.get("nodeId") != null && (old == null || longValue(meta.get("nodeId")) != old.getId()))
                validation("다른 노드의 ID를 소유 Point에 사용할 수 없습니다.");
            NodeLocation location = locationFor(layer, props, old, selectedDefault, request.protocolVersion());
            Coord c = coord(geometry.get("coordinates"));
            candidates.computeIfAbsent(editorId, key -> new ArrayList<>()).add(c);
            pointSpecs.put(editorId, new PointSpec(editorId, c, props)); nodeLocations.put(editorId, location);
        }
        for (Object item : featureList) {
            Map<String,Object> feature = map(item), geometry = map(feature.get("geometry"));
            if (!"LineString".equals(geometry.get("type"))) continue;
            Map<String,Object> props = mapOrEmpty(feature.get("properties")), meta = mapOrEmpty(props.get("overlayable"));
            UUID featureId = uuid(meta.get("featureId"), feature.get("id"));
            if (!featureIds.add(featureId)) validation("중복된 feature ID입니다.");
            List<Coord> coords = coords(geometry.get("coordinates"));
            if (coords.size() < 2) validation("LineString은 점이 2개 이상이어야 합니다.");
            List<VertexRef> refs = parseVertexRefs(meta, coords, byEditor, request.protocolVersion());
            NodeLocation lineLocation = props.containsKey("location") ? checkedLocation(layer, parseLocation(props.get("location"))) : selectedDefault;
            for (int i=0; i<coords.size(); i++) {
                VertexRef ref = refs.get(i);
                if (ref.nodeId != null) {
                    Node target = foreign.get(ref.nodeId);
                    if (target == null || !Objects.equals(ref.ownerLayerId, target.getLayer().getId())) conflict();
                    if (meters(coords.get(i), new Coord(target.getLng(),target.getLat())) > COORD_EPSILON_METERS)
                        validation("외부 참조 끝점의 좌표는 원본과 같아야 합니다.");
                    continue;
                }
                UUID editorId = ref.editorId;
                if (editorId == null) editorId = nearestEditor(coords.get(i), candidates, byEditor, nodeLocations, lineLocation);
                if (editorId == null) editorId = UUID.randomUUID();
                refs.set(i, new VertexRef(editorId,null,null));
                candidates.computeIfAbsent(editorId, key -> new ArrayList<>()).add(coords.get(i));
                nodeLocations.putIfAbsent(editorId, byEditor.containsKey(editorId) ? nodeLocation(byEditor.get(editorId)) : lineLocation);
            }
            lineSpecs.add(new LineSpec(featureId, List.copyOf(refs), coords, props));
        }
        Map<UUID,Coord> resolved = resolveCoordinates(candidates, byEditor);
        for (LineSpec line : lineSpecs) for (VertexRef ref : line.refs)
            if (ref.editorId != null && byEditor.containsKey(ref.editorId) && !pointSpecs.containsKey(ref.editorId))
                validation("LineString이 참조하는 Point는 먼저 선에서 분리해야 삭제할 수 있습니다: " + ref.editorId);
        List<Node> removed = oldNodes.stream().filter(n -> n.getEditorId() == null || !candidates.containsKey(n.getEditorId())).toList();
        Set<Long> removedIds = removed.stream().map(Node::getId).collect(Collectors.toSet());
        List<Edge> incidentForeign = initiallyOwnedIds.isEmpty() ? List.of()
                : edges.findForeignIncidentWithNodes(id, initiallyOwnedIds);
        for (Edge edge : incidentForeign) {
            entityManager.refresh(edge);
            if (removedIds.contains(edge.getFromNode().getId()) || removedIds.contains(edge.getToNode().getId()))
                validation("다른 작업 화면에서 연결 중인 Point는 먼저 연결을 삭제해야 합니다.");
            if (edge.getLayer() != null && !locked.containsKey(edge.getLayer().getId())) conflict();
        }
        Map<UUID,Node> current = new LinkedHashMap<>();
        Set<Long> changedNodeIds = new HashSet<>();
        List<Node> persistedChanges = new ArrayList<>();
        for (UUID editorId : candidates.keySet()) {
            Node node = byEditor.get(editorId); PointSpec point = pointSpecs.get(editorId);
            Coord c = resolved.get(editorId); NodeLocation location = checkedLocation(layer,nodeLocations.get(editorId));
            boolean changed = node == null || Double.compare(c.lng, node.getLng()) != 0
                    || Double.compare(c.lat, node.getLat()) != 0
                    || !nodeLocation(node).equals(location) || pointChanges(node, point);
            if (node == null) node = Node.builder().layer(layer).editorId(editorId).nodeType(NodeType.WAYPOINT).build();
            else if (meters(c,new Coord(node.getLng(),node.getLat())) > COORD_EPSILON_METERS
                    || !nodeLocation(node).equals(location) || pointChanges(node,point)) changedNodeIds.add(node.getId());
            if (!explicitlyChangedNodes.contains(node.getId()) && !explicitlyChangedEditors.contains(editorId)) {
                Node parent = location.buildingNodeId() == null ? null : nodes.findById(location.buildingNodeId()).orElseThrow();
                places.validateNodeChange(node, point == null ? node.getName() : string(point.props.get("name")),
                        point == null ? node.getNodeType() : nodeType(point.props), parent, location.floor(), location.floorOrder(),
                        point == null ? node.getRoomNumber() : string(point.props.get("roomNumber")),
                        point == null ? node.isSearchable() : bool(point.props.get("searchable")));
            }
            node.setLat(c.lat); node.setLng(c.lng); applyLocation(node,location);
            if (point != null) {
                node.setName(string(point.props.get("name"))); node.setRoomNumber(string(point.props.get("roomNumber")));
                node.setNodeType(nodeType(point.props)); node.setSearchable(bool(point.props.get("searchable")));
                node.setProperties(domainProperties(point.props));
            }
            if (node.getNodeType() == NodeType.SYMBOLIC) validation("상징 건물 노드는 경로 Point로 저장할 수 없습니다.");
            validateSearchable(node); current.put(editorId,nodes.save(node));
            if (changed) persistedChanges.add(node);
        }
        Set<Long> retainedEdges = new HashSet<>();
        for (LineSpec line : lineSpecs) {
            EdgeType type = edgeType(line.props);
            boolean indoor = !Boolean.FALSE.equals(line.props.get("indoor"));
            boolean bidirectional = !Boolean.FALSE.equals(line.props.get("bidirectional"));
            List<?> weights = line.props.get("weights") instanceof List<?> w ? w : null;
            if (weights != null && "MANUAL".equalsIgnoreCase(Objects.toString(line.props.get("weightMode"),""))
                    && weights.size() != line.refs.size()-1) validation("weights는 간선 구간마다 하나씩 필요합니다.");
            for (int i=0;i<line.refs.size()-1;i++) {
                Node from = vertexNode(line.refs.get(i),current,foreign), to = vertexNode(line.refs.get(i+1),current,foreign);
                if (from.getId().equals(to.getId())) validation("간선의 두 끝점은 달라야 합니다.");
                Edge edge = oldEdges.stream().filter(e -> !retainedEdges.contains(e.getId()) && line.featureId.equals(e.getEditorFeatureId())
                        && e.getFromNode().getId().equals(from.getId()) && e.getToNode().getId().equals(to.getId())).findFirst().orElse(null);
                boolean fresh = edge == null;
                if (fresh) edge = Edge.builder().fromNode(from).toNode(to).layer(layer).editorId(UUID.randomUUID()).build();
                WeightMode mode = weightMode(line.props.get("weightMode"), fresh ? WeightMode.AUTO : edge.getWeightMode());
                double weight;
                if (mode == WeightMode.AUTO) weight = distance(from,to);
                else if (weights != null) {
                    if (weights.size() != line.refs.size()-1) validation("weights는 간선 구간마다 하나씩 필요합니다.");
                    weight = positiveWeight(weights.get(i));
                }
                else if (!fresh) weight = edge.getWeight();
                else { validation("새 MANUAL 구간에는 weights가 필요합니다."); return null; }
                edge.setWeight(weight); edge.setWeightMode(mode); edge.setEdgeType(type); edge.setIndoor(indoor); edge.setBidirectional(bidirectional);
                edge.setProperties(domainProperties(line.props)); edge.setEditorFeatureId(line.featureId); edge.setEditorSegmentIndex(i);
                retainedEdges.add(edges.save(edge).getId());
            }
        }
        entityManager.flush();
        if (hasPlaceChanges(request.placeChanges())) {
            Map<UUID,Long> editorNodeIds = new LinkedHashMap<>();
            current.forEach((editor, node) -> editorNodeIds.put(editor, node.getId()));
            places.apply(request.placeChanges(), editorNodeIds);
        }
        places.beforeDelete(removedIds);
        edges.deleteAll(oldEdges.stream().filter(e -> !retainedEdges.contains(e.getId())).toList()); edges.flush();
        nodes.deleteAll(removed);
        Set<Long> affectedOwners = new TreeSet<>(); affectedOwners.add(id);
        affectedOwners.addAll(placeOwners);
        for (Edge edge : incidentForeign) if (changedNodeIds.contains(edge.getFromNode().getId()) || changedNodeIds.contains(edge.getToNode().getId())) {
            if (edge.getWeightMode() == WeightMode.AUTO) edge.setWeight(distance(edge.getFromNode(),edge.getToNode()));
            if (edge.getLayer() != null) affectedOwners.add(edge.getLayer().getId());
        }
        layer.setDefaultLocation(locationMap(selectedDefault)); applyImageTransforms(layer,request.images());
        for (Long affected : affectedOwners) bump(locked.get(affected));
        publish(persistedChanges,removed); edges.flush(); nodes.flush(); layers.flush();
        places.nodesSaved(persistedChanges.stream().map(Node::getId).toList());
        return snapshotOf(layer, request.protocolVersion());
    }

    @Transactional
    public ImageMeta uploadImage(long layerId, long expectedRevision, MultipartFile file) {
        return uploadImage(layerId, expectedRevision, file, 2);
    }

    @Transactional
    public ImageMeta uploadImage(long layerId, long expectedRevision, MultipartFile file, Integer protocolVersion) {
        MapLayer layer = lock(layerId, expectedRevision);
        requireProtocol(layer, protocolVersion);
        if (layer.getKind() == LayerKind.SHARED_PATHS) validation("공용 경로에서는 기존 도면 이미지를 참조하세요.");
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
        deleteImage(layerId,imageId,expectedRevision,2);
    }

    @Transactional
    public void deleteImage(long layerId, UUID imageId, long expectedRevision, Integer protocolVersion) {
        MapLayer layer = lock(layerId, expectedRevision);
        requireProtocol(layer, protocolVersion);
        OverlayImage image = image(layerId, imageId); images.delete(image); bump(layer);
    }

    @Transactional
    public long createVerticalConnection(VerticalConnectionRequest request) {
        Node from = nodes.findById(request.sourceNodeId()).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
        Node to = nodes.findById(request.targetNodeId()).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
        if (from.getLayer() == null || to.getLayer() == null || from.getId().equals(to.getId()))
            validation("서로 다른 관리 노드 두 개를 선택해야 합니다.");
        long sourceLayerId = from.getLayer().getId(), targetLayerId = to.getLayer().getId();
        Map<Long,Long> expected = new TreeMap<>(); expected.put(sourceLayerId,request.sourceExpectedRevision());
        if (sourceLayerId == targetLayerId && request.sourceExpectedRevision() != request.targetExpectedRevision()) conflict();
        expected.put(targetLayerId,request.targetExpectedRevision());
        Set<Long> dependencyIds = new TreeSet<>(expected.keySet());
        for (Object[] ownership : edges.findIncidentOwnership(List.of(from.getId(),to.getId())))
            if (ownership[1] != null) dependencyIds.add((Long)ownership[1]);
        List<MapLayer> owners = new ArrayList<>();
        for (Long ownerId : dependencyIds) {
            MapLayer owner = layers.findLockedById(ownerId).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
            entityManager.refresh(owner,LockModeType.PESSIMISTIC_WRITE);
            if (expected.containsKey(ownerId)) {
                if (owner.getRevision() != expected.get(ownerId)) conflict();
                requireProtocol(owner,request.protocolVersion());
            }
            owners.add(owner);
        }
        for (Long nodeId : new TreeSet<>(List.of(from.getId(),to.getId()))) {
            Node locked = nodes.findLockedById(nodeId).orElseThrow(); entityManager.refresh(locked,LockModeType.PESSIMISTIC_WRITE);
        }
        if (from.getLayer() == null || to.getLayer() == null || from.getLayer().getId() != sourceLayerId || to.getLayer().getId() != targetLayerId) conflict();
        if (from.getParentNode() == null || to.getParentNode() == null
                || !from.getParentNode().getId().equals(to.getParentNode().getId()) || from.getFloor().equals(to.getFloor()))
            validation("실제 소속이 같은 건물의 서로 다른 층만 연결할 수 있습니다.");
        EdgeType type;
        try { type=EdgeType.valueOf(request.transport().toUpperCase(Locale.ROOT)); }
        catch (RuntimeException e) { validation("transport는 STAIR 또는 ELEVATOR여야 합니다."); return -1; }
        if (type != EdgeType.STAIR && type != EdgeType.ELEVATOR) validation("transport는 STAIR 또는 ELEVATOR여야 합니다.");
        positiveWeight(request.weight());
        places.validateNodeChange(from, from.getName(), NodeType.VERTICAL_LINK, from.getParentNode(),
                from.getFloor(), from.getFloorOrder(), from.getRoomNumber(), from.isSearchable());
        places.validateNodeChange(to, to.getName(), NodeType.VERTICAL_LINK, to.getParentNode(),
                to.getFloor(), to.getFloorOrder(), to.getRoomNumber(), to.isSearchable());
        from.setNodeType(NodeType.VERTICAL_LINK); to.setNodeType(NodeType.VERTICAL_LINK);
        // Compatibility endpoint: unowned legacy connections can be explicitly
        // adopted by the transfer tool. V2 editors create owned snapshot edges.
        Edge edge = edges.save(Edge.builder().fromNode(from).toNode(to).weight(request.weight()).weightMode(WeightMode.MANUAL)
                .edgeType(type).indoor(true).bidirectional(request.bidirectional()).properties(new LinkedHashMap<>()).build());
        owners.forEach(this::bump); entityManager.flush();
        places.nodesSaved(List.of(from.getId(), to.getId()));
        publish(List.of(from,to),List.of()); return edge.getId();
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

    private Snapshot snapshotOf(MapLayer layer, Integer protocolVersion) {
        List<PlaceView> catalogue = isV3(protocolVersion) ? placeCatalog.all() : List.of();
        Map<Long,PlaceView> placeByNode = new HashMap<>();
        for (PlaceView place : catalogue) place.members().forEach(member -> placeByNode.put(member.nodeId(), place));
        List<Node> layerNodes = nodes.findAllByLayerIdOrderById(layer.getId());
        List<Map<String,Object>> features = new ArrayList<>();
        for (Node node : layerNodes) features.add(pointFeature(node,false,placeByNode));
        List<Edge> layerEdges = edges.findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(layer.getId());
        Map<UUID,List<Edge>> grouped = layerEdges.stream().collect(Collectors.groupingBy(
                e -> Optional.ofNullable(e.getEditorFeatureId()).orElse(e.getEditorId()),LinkedHashMap::new,Collectors.toList()));
        for (var entry : grouped.entrySet()) features.add(lineFeature(layer,entry.getKey(),entry.getValue()));
        Map<Long,Node> references = new LinkedHashMap<>();
        for (Edge edge : layerEdges) for (Node node : List.of(edge.getFromNode(),edge.getToNode()))
            if (node.getLayer() == null || !node.getLayer().getId().equals(layer.getId())) references.put(node.getId(),node);
        Map<Long,Long> revisions = new LinkedHashMap<>();
        for (Node node : references.values()) if (node.getLayer() != null)
            revisions.put(node.getLayer().getId(),node.getLayer().getRevision());
        Set<Long> ownedIds = layerNodes.stream().map(Node::getId).collect(Collectors.toSet());
        if (!ownedIds.isEmpty()) for (Object[] ownership : edges.findIncidentOwnership(ownedIds)) {
            Long ownerId = (Long)ownership[1];
            if (ownerId != null && !ownerId.equals(layer.getId()) && !revisions.containsKey(ownerId))
                revisions.put(ownerId,find(ownerId).getRevision());
        }
        Set<UUID> visiblePlaces = new HashSet<>();
        Set<Long> visibleNodes = new HashSet<>(ownedIds); visibleNodes.addAll(references.keySet());
        for (Long nodeId : visibleNodes) {
            PlaceView place = placeByNode.get(nodeId);
            if (place != null) {
                visiblePlaces.add(place.id());
                if (place.buildingPlaceId() != null) visiblePlaces.add(place.buildingPlaceId());
                place.members().stream().map(member -> member.layerId()).filter(Objects::nonNull)
                        .filter(ownerId -> ownerId != layer.getId())
                        .forEach(ownerId -> revisions.putIfAbsent(ownerId,find(ownerId).getRevision()));
            }
        }
        Map<String,Object> collection = new LinkedHashMap<>(); collection.put("type","FeatureCollection"); collection.put("features",features);
        return new Snapshot(layer.getId(),layer.getRevision(),collection,
                images.findMetadataByLayerId(layer.getId()).stream().map(i -> imageMeta(layer.getId(), i)).toList(),
                isV3(protocolVersion) ? 3 : 2,defaultLocation(layer),revisions,
                references.values().stream().map(n -> pointFeature(n,true,placeByNode)).toList(),
                locationList(layer), catalogue.stream().filter(place -> visiblePlaces.contains(place.id())).toList());
    }

    private Map<String,Object> pointFeature(Node node, boolean reference, Map<Long,PlaceView> placeByNode) {
        Map<String,Object> meta = new LinkedHashMap<>();
        meta.put("kind", reference ? "node-reference" : "node"); meta.put("nodeId",node.getId());
        meta.put("editorId",node.getEditorId() == null ? null : node.getEditorId().toString());
        PlaceView place = placeByNode.get(node.getId());
        if (place != null) {
            var member = place.members().stream().filter(candidate -> candidate.nodeId() == node.getId()).findFirst().orElseThrow();
            meta.put("placeId", place.id().toString()); meta.put("placeRole", member.role());
            meta.put("isPrimary", member.primary()); meta.put("placeVersion", place.version());
        }
        if (reference) meta.put("ownerLayerId",node.getLayer() == null ? null : node.getLayer().getId());
        Map<String,Object> props = new LinkedHashMap<>();
        props.put("overlayable",meta); props.put("name",node.getName()); props.put("nodeType",node.getNodeType().name());
        props.put("searchable",node.isSearchable()); props.put("roomNumber",node.getRoomNumber());
        props.put("location",locationMap(nodeLocation(node))); props.put("data",copyMap(node.getProperties()));
        return feature(reference ? "node-ref-"+node.getId() : node.getEditorId().toString(),"Point",
                new ArrayList<>(List.of(node.getLng(),node.getLat())),props);
    }

    private Map<String,Object> lineFeature(MapLayer layer, UUID featureId, List<Edge> chain) {
        chain.sort(Comparator.comparing(e -> Optional.ofNullable(e.getEditorSegmentIndex()).orElse(0)));
        List<Node> ordered = new ArrayList<>(); ordered.add(chain.getFirst().getFromNode());
        for (Edge edge : chain) ordered.add(edge.getToNode());
        Map<String,Object> meta = new LinkedHashMap<>(); meta.put("kind","edge-chain"); meta.put("featureId",featureId.toString());
        boolean local = ordered.stream().allMatch(n -> n.getLayer() != null && n.getLayer().getId().equals(layer.getId()));
        if (local) meta.put("vertexNodeIds",ordered.stream().map(n -> n.getEditorId().toString()).toList());
        meta.put("vertexRefs",ordered.stream().map(n -> {
            Map<String,Object> ref = new LinkedHashMap<>();
            if (n.getLayer() != null && n.getLayer().getId().equals(layer.getId())) ref.put("editorId",n.getEditorId().toString());
            else { ref.put("nodeId",n.getId()); ref.put("ownerLayerId",n.getLayer() == null ? null : n.getLayer().getId()); }
            return ref;
        }).toList());
        meta.put("segmentEdgeIds",chain.stream().map(Edge::getId).toList());
        Edge exemplar = chain.getFirst();
        Map<String,Object> props = new LinkedHashMap<>(); props.put("overlayable",meta);
        props.put("edgeType",exemplar.getEdgeType().name()); props.put("indoor",exemplar.isIndoor());
        props.put("bidirectional",exemplar.isBidirectional()); props.put("data",copyMap(exemplar.getProperties()));
        props.put("weightMode",exemplar.getWeightMode().name()); props.put("weights",chain.stream().map(Edge::getWeight).toList());
        List<List<Double>> coords = ordered.stream().map(n -> new ArrayList<>(List.of(n.getLng(),n.getLat())))
                .collect(Collectors.toCollection(ArrayList::new));
        return feature(featureId.toString(),"LineString",coords,props);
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

    private UUID nearestEditor(Coord c, Map<UUID,List<Coord>> candidates, Map<UUID,Node> existing,
                               Map<UUID,NodeLocation> requested, NodeLocation location) {
        UUID best = null; double distance = SNAP_METERS;
        for (var entry : candidates.entrySet()) if (location.equals(requested.get(entry.getKey()))) for (Coord candidate : entry.getValue()) {
            double d = meters(c,candidate); if (d <= distance) { distance=d; best=entry.getKey(); }
        }
        for (var entry : existing.entrySet()) if (location.equals(requested.getOrDefault(entry.getKey(),nodeLocation(entry.getValue())))) {
            double d = meters(c,new Coord(entry.getValue().getLng(),entry.getValue().getLat()));
            if (d <= distance) { distance=d; best=entry.getKey(); }
        }
        return best;
    }

    private void applyImageTransforms(MapLayer layer, List<ImageTransform> transforms) {
        if (transforms == null || transforms.isEmpty()) return;
        Map<UUID,OverlayImageRepository.Metadata> owned = images.findMetadataByLayerId(layer.getId()).stream()
                .collect(Collectors.toMap(OverlayImageRepository.Metadata::getId, image -> image));
        Map<UUID,ImageTransform> latest = new LinkedHashMap<>();
        for (ImageTransform transform : transforms) latest.put(transform.id(), transform);
        for (ImageTransform t : latest.values()) {
            OverlayImageRepository.Metadata image = owned.get(t.id());
            if (image == null) validation("레이어에 없는 이미지입니다: " + t.id());
            double opacity = Math.clamp(t.opacity(), 0, 1);
            Map<String,Object> geo = t.geo() == null ? new LinkedHashMap<>() : t.geo();
            if (Double.compare(image.getOpacity(), opacity) == 0 && Double.compare(image.getScale(), t.scale()) == 0
                    && Double.compare(image.getRotation(), t.rotation()) == 0 && Double.compare(image.getX(), t.x()) == 0
                    && Double.compare(image.getY(), t.y()) == 0 && image.getNaturalWidth() == t.naturalWidth()
                    && image.getNaturalHeight() == t.naturalHeight() && Objects.equals(image.getGeo(), geo)) continue;
            if (images.updateTransform(layer.getId(), t.id(), opacity, t.scale(), t.rotation(), t.x(), t.y(),
                    t.naturalWidth(), t.naturalHeight(), geo) != 1) validation("레이어에 없는 이미지입니다: " + t.id());
        }
    }

    private MapLayer lock(long id, long expected) {
        MapLayer layer = layers.findLockedById(id).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
        entityManager.refresh(layer,LockModeType.PESSIMISTIC_WRITE);
        if (layer.getRevision() != expected) throw new CustomException(ErrorCode.LAYER_CONFLICT,
                "expectedRevision=%d, currentRevision=%d".formatted(expected, layer.getRevision()));
        return layer;
    }
    private MapLayer find(long id) { return layers.findById(id).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND)); }
    private void bump(MapLayer l) { l.setRevision(l.getRevision() + 1); }
    private Summary summary(MapLayer layer) {
        Node building = layer.getBuildingNode();
        return new Summary(layer.getId(),layer.getName(),building == null ? null : building.getId(),
                building == null ? null : buildingCode(building),building == null ? null : building.getName(),
                layer.getFloor(),layer.getFloorOrder(),layer.getRevision(),layer.getUpdatedAt(),layer.getKind(),
                locationList(layer),
                defaultLocation(layer),requiresV2(layer));
    }

    private List<Location> locationList(MapLayer layer) {
        return locations.findAllByLayerIdOrderById(layer.getId()).stream().map(l -> new Location(l.getBuildingNode().getId(),
                buildingCode(l.getBuildingNode()),l.getBuildingNode().getName(),l.getFloor(),l.getFloorOrder())).toList();
    }

    private String buildingCode(Node building) {
        return Objects.toString(building.getProperties().get("buildingCode"),building.getName());
    }
    private boolean requiresV2(MapLayer layer) {
        if (layer.getKind() == LayerKind.SHARED_PATHS) return true;
        NodeLocation primary = new NodeLocation(layer.getBuildingNode().getId(),layer.getFloor(),layer.getFloorOrder());
        List<MapLayerLocation> registered = locations.findAllByLayerIdOrderById(layer.getId());
        if (!primary.equals(defaultLocation(layer)) || registered.size() != 1
                || !primary.equals(nodeLocation(registered.getFirst()))) return true;
        List<Node> owned = nodes.findAllByLayerIdOrderById(layer.getId());
        if (owned.stream().anyMatch(n -> !primary.equals(nodeLocation(n)))) return true;
        if (!owned.isEmpty() && edges.findIncidentOwnership(owned.stream().map(Node::getId).toList()).stream()
                .anyMatch(o -> o[1] != null && !o[1].equals(layer.getId()))) return true;
        return edges.findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(layer.getId()).stream().anyMatch(e ->
                e.getFromNode().getLayer() == null || e.getToNode().getLayer() == null
                || !e.getFromNode().getLayer().getId().equals(layer.getId()) || !e.getToNode().getLayer().getId().equals(layer.getId()));
    }
    private static boolean isV2(Integer version) { return version != null && (version == 2 || version == 3); }
    private static boolean isV3(Integer version) { return version != null && version == 3; }
    private void requireProtocol(MapLayer layer,Integer version) {
        if (version != null && version != 1 && version != 2 && version != 3) validation("지원하지 않는 protocolVersion입니다.");
        if (!isV2(version) && requiresV2(layer)) validation("이 작업 화면에는 protocolVersion=2를 지원하는 Overlayable이 필요합니다.");
    }
    private static boolean hasPlaceChanges(ChangeSet changes) {
        return changes != null && changes.places() != null && !changes.places().isEmpty();
    }
    private static void requirePlaceProtocol(Integer version, ChangeSet changes) {
        if (changes != null && !isV3(version)) validation("장소 관계 변경에는 protocolVersion=3이 필요합니다.");
    }
    private Map<Long,MapLayer> lockPlaceOwners(long id, long revision, ChangeSet changes, Map<Long,Long> references) {
        Set<Long> ids = new TreeSet<>(); ids.add(id);
        if (hasPlaceChanges(changes)) ids.addAll(places.affectedLayerIds(changes));
        Map<Long,MapLayer> locked = new LinkedHashMap<>();
        for (Long ownerId : ids) {
            MapLayer owner = layers.findLockedById(ownerId).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND));
            entityManager.refresh(owner, LockModeType.PESSIMISTIC_WRITE);
            Long expected = ownerId == id ? revision : references == null ? null : references.get(ownerId);
            if (expected == null || owner.getRevision() != expected) conflict();
            locked.put(ownerId, owner);
        }
        if (hasPlaceChanges(changes)) {
            places.lockNodes(changes, Map.of());
            if (!ids.containsAll(places.affectedLayerIds(changes))) conflict();
        }
        return locked;
    }
    private Set<Long> explicitPlaceNodeIds(ChangeSet changes) {
        Set<Long> result = new HashSet<>();
        if (hasPlaceChanges(changes)) for (var change : changes.places()) {
            if (change == null) validation("장소 변경 항목은 null일 수 없습니다.");
            if (change.id() != null) placeCatalog.find(change.id())
                    .ifPresent(place -> place.members().forEach(member -> result.add(member.nodeId())));
            if (change.members() != null) change.members().stream().filter(Objects::nonNull)
                    .map(member -> member.nodeId()).filter(Objects::nonNull).forEach(result::add);
        }
        return result;
    }
    private Set<UUID> explicitPlaceEditors(ChangeSet changes) {
        Set<UUID> result = new HashSet<>();
        if (hasPlaceChanges(changes)) for (var change : changes.places()) {
            if (change == null) validation("장소 변경 항목은 null일 수 없습니다.");
            if (change.members() != null) change.members().stream().filter(Objects::nonNull)
                    .map(member -> member.editorId()).filter(Objects::nonNull).forEach(result::add);
        }
        return result;
    }
    private static void conflict() { throw new CustomException(ErrorCode.LAYER_CONFLICT); }
    private static NodeLocation sharedLocation() { return new NodeLocation(null,"0",0); }
    private NodeLocation defaultLocation(MapLayer layer) {
        if (layer.getKind() == LayerKind.SHARED_PATHS) return sharedLocation();
        if (layer.getDefaultLocation() == null || layer.getDefaultLocation().isEmpty())
            return new NodeLocation(layer.getBuildingNode().getId(),layer.getFloor(),layer.getFloorOrder());
        return parseLocation(layer.getDefaultLocation());
    }
    private NodeLocation nodeLocation(Node node) {
        return new NodeLocation(node.getParentNode() == null ? null : node.getParentNode().getId(),node.getFloor(),node.getFloorOrder());
    }
    private NodeLocation nodeLocation(MapLayerLocation location) {
        return new NodeLocation(location.getBuildingNode().getId(),location.getFloor(),location.getFloorOrder());
    }
    private NodeLocation parseLocation(Object raw) {
        Map<String,Object> value = map(raw);
        if (!value.containsKey("buildingNodeId") || string(value.get("floor")) == null || !(value.get("floorOrder") instanceof Number))
            validation("location에는 buildingNodeId, floor, floorOrder가 필요합니다.");
        double order = ((Number)value.get("floorOrder")).doubleValue();
        if (!Double.isFinite(order) || order != Math.rint(order) || order < Integer.MIN_VALUE || order > Integer.MAX_VALUE)
            validation("floorOrder는 정수여야 합니다.");
        return new NodeLocation(value.get("buildingNodeId") == null ? null : longValue(value.get("buildingNodeId")),
                string(value.get("floor")),(int)order);
    }
    private static Map<String,Object> locationMap(NodeLocation location) {
        Map<String,Object> map = new LinkedHashMap<>(); map.put("buildingNodeId",location.buildingNodeId());
        map.put("floor",location.floor()); map.put("floorOrder",location.floorOrder()); return map;
    }
    private NodeLocation checkedLocation(MapLayer layer,NodeLocation location) {
        if (location == null || location.floor() == null || location.floor().isBlank() || location.floor().length() > 20 || location.floorOrder() == null)
            validation("유효한 건물·층 소속이 필요합니다.");
        NodeLocation normalized = new NodeLocation(location.buildingNodeId(),location.floor().trim(),location.floorOrder());
        if (layer.getKind() == LayerKind.SHARED_PATHS) {
            if (!sharedLocation().equals(normalized)) validation("공용 중간점에는 건물·층을 지정할 수 없습니다. 건물 끝점은 참조로 연결하세요.");
        } else if (locations.findAllByLayerIdOrderById(layer.getId()).stream().noneMatch(l -> nodeLocation(l).equals(normalized)))
            validation("이 도면에 등록되지 않은 건물·층입니다.");
        return normalized;
    }
    private NodeLocation locationFor(MapLayer layer,Map<String,Object> props,Node old,NodeLocation fallback,Integer version) {
        NodeLocation location = props.containsKey("location") ? parseLocation(props.get("location")) : old == null ? fallback : nodeLocation(old);
        if (!isV2(version) && old != null && !location.equals(nodeLocation(old))) validation("소속 편집에는 protocolVersion=2가 필요합니다.");
        return checkedLocation(layer,location);
    }
    private void applyLocation(Node node,NodeLocation location) {
        node.setParentNode(location.buildingNodeId() == null ? null : nodes.findById(location.buildingNodeId()).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND)));
        node.setFloor(location.floor()); node.setFloorOrder(location.floorOrder());
    }
    private static void validateLocationInput(LocationInput input) {
        if (input == null || input.buildingCode() == null || input.buildingCode().isBlank() || input.buildingCode().length() > 40
                || input.buildingName() == null || input.buildingName().isBlank() || input.buildingName().length() > 200
                || input.floor() == null || input.floor().isBlank() || input.floor().length() > 20 || input.floorOrder() == null)
            validation("건물 코드·이름·층·층 순서가 필요합니다.");
    }
    private List<MapLayerLocation> resolveLocations(MapLayer layer,List<LocationInput> requested) {
        List<MapLayerLocation> result = new ArrayList<>(); Map<String,Integer> seen = new HashMap<>();
        for (LocationInput input : requested) {
            validateLocationInput(input); Node building = findOrCreateBuilding(input.buildingCode(),input.buildingName());
            List<MapLayerLocation> sameFloor = locations.findAllByBuildingNodeIdAndFloorIgnoreCase(building.getId(),input.floor().trim());
            if (sameFloor.stream().anyMatch(l -> l.getFloorOrder() != input.floorOrder()))
                validation("이미 등록된 건물·층과 floorOrder가 다릅니다.");
            String floor = sameFloor.isEmpty() ? input.floor().trim() : sameFloor.getFirst().getFloor();
            String key = building.getId()+":"+input.floor().trim().toLowerCase(Locale.ROOT);
            Integer previous = seen.putIfAbsent(key,input.floorOrder());
            if (previous != null) { if (!previous.equals(input.floorOrder())) validation("같은 층에 서로 다른 순서를 지정할 수 없습니다."); continue; }
            result.add(MapLayerLocation.builder().layer(layer).buildingNode(building).floor(floor).floorOrder(input.floorOrder()).build());
        }
        return result;
    }
    private void registerLocations(MapLayer layer,List<LocationInput> requested) { locations.saveAllAndFlush(resolveLocations(layer,requested)); }
    private static boolean pointChanges(Node node,PointSpec point) {
        return point != null && (!Objects.equals(node.getName(),string(point.props.get("name")))
                || !Objects.equals(node.getRoomNumber(),string(point.props.get("roomNumber")))
                || node.getNodeType() != nodeType(point.props) || node.isSearchable() != bool(point.props.get("searchable"))
                || !Objects.equals(node.getProperties(),domainProperties(point.props)));
    }
    private static long longValue(Object raw) {
        if (!(raw instanceof Number number)) { validation("숫자 ID가 필요합니다."); return -1; }
        double d = number.doubleValue(); long l = number.longValue();
        if (!Double.isFinite(d) || d != l || l <= 0) validation("양의 정수 ID가 필요합니다.");
        return l;
    }
    private Set<Long> referencedNodeIds(List<?> features) {
        Set<Long> ids = new TreeSet<>();
        for (Object item : features) {
            Map<String,Object> meta = mapOrEmpty(mapOrEmpty(map(item).get("properties")).get("overlayable"));
            if (meta.containsKey("vertexRefs") && !(meta.get("vertexRefs") instanceof List<?>)) validation("vertexRefs는 배열이어야 합니다.");
            if (meta.get("vertexRefs") instanceof List<?> refs) for (Object raw : refs) {
                Map<String,Object> ref = vertexMap(raw); if (ref.get("nodeId") != null) ids.add(longValue(ref.get("nodeId")));
            }
        }
        return ids;
    }
    private List<VertexRef> parseVertexRefs(Map<String,Object> meta,List<Coord> coords,Map<UUID,Node> existing,Integer version) {
        List<VertexRef> result = new ArrayList<>();
        if (meta.get("vertexRefs") instanceof List<?> refs && refs.stream().anyMatch(r -> vertexMap(r).get("nodeId") != null)) {
            if (!isV2(version)) validation("외부 끝점에는 protocolVersion=2가 필요합니다.");
            if (refs.size() != coords.size()) validation("외부 끝점 선의 vertexRefs와 coordinates 길이가 다릅니다. 참조를 명시적으로 갱신하세요.");
            for (Object raw : refs) {
                Map<String,Object> ref = vertexMap(raw);
                if (ref.get("nodeId") != null) {
                    if (ref.get("editorId") != null) validation("끝점은 local 또는 reference 중 하나여야 합니다.");
                    result.add(new VertexRef(null,longValue(ref.get("nodeId")),longValue(ref.get("ownerLayerId"))));
                } else result.add(new VertexRef(strictUuid(ref.get("editorId")),null,null));
            }
            return result;
        }
        List<UUID> ids;
        // V2 vertexRefs are authoritative; old clients retain vertexNodeIds.
        if (isV2(version) && meta.get("vertexRefs") instanceof List<?> refs) ids = refs.stream().map(r -> strictUuid(vertexMap(r).get("editorId"))).collect(Collectors.toCollection(ArrayList::new));
        else if (meta.get("vertexNodeIds") instanceof List<?>) ids = uuidList(meta.get("vertexNodeIds"));
        else if (meta.get("vertexRefs") instanceof List<?> refs) ids = refs.stream().map(r -> strictUuid(vertexMap(r).get("editorId"))).collect(Collectors.toCollection(ArrayList::new));
        else ids = new ArrayList<>();
        ids = reconcileVertexIds(ids,coords,existing);
        while (ids.size() < coords.size()) ids.add(null);
        for (UUID editor : ids) result.add(new VertexRef(editor,null,null));
        return result;
    }
    private static Map<String,Object> vertexMap(Object raw) {
        Map<String,Object> ref = raw == null ? new LinkedHashMap<>() : map(raw);
        if (ref.get("nodeId") == null && ref.get("ownerLayerId") != null) validation("ownerLayerId에는 nodeId가 필요합니다.");
        return ref;
    }
    private static UUID strictUuid(Object value) {
        if (value == null) return null;
        try { return UUID.fromString(value.toString()); } catch (RuntimeException e) { validation("올바른 editorId UUID가 필요합니다."); return null; }
    }
    private static Node vertexNode(VertexRef ref,Map<UUID,Node> local,Map<Long,Node> foreign) {
        return ref.nodeId == null ? local.get(ref.editorId) : foreign.get(ref.nodeId);
    }
    private static WeightMode weightMode(Object raw,WeightMode fallback) {
        if (raw == null) return fallback;
        try { return WeightMode.valueOf(raw.toString().toUpperCase(Locale.ROOT)); }
        catch (RuntimeException e) { validation("weightMode는 AUTO 또는 MANUAL이어야 합니다."); return null; }
    }
    private static double positiveWeight(Object raw) {
        if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() <= 0) {
            validation("MANUAL weights는 0보다 큰 유한 숫자여야 합니다."); return -1;
        }
        return ((Number)raw).doubleValue();
    }
    private ImageMeta imageMeta(OverlayImage i) { return new ImageMeta(i.getId(), i.getName(), i.getContentType(), i.getSizeBytes(), i.getContentHash(),
            "/api/admin/layers/%d/images/%s/content".formatted(i.getLayer().getId(), i.getId()), i.getOpacity(), i.getScale(), i.getRotation(),
            i.getX(), i.getY(), i.getNaturalWidth(), i.getNaturalHeight(), i.getGeo()); }
    private ImageMeta imageMeta(long layerId, OverlayImageRepository.Metadata i) {
        return new ImageMeta(i.getId(), i.getName(), i.getContentType(), i.getSizeBytes(), i.getContentHash(),
                "/api/admin/layers/%d/images/%s/content".formatted(layerId, i.getId()), i.getOpacity(), i.getScale(), i.getRotation(),
                i.getX(), i.getY(), i.getNaturalWidth(), i.getNaturalHeight(), i.getGeo());
    }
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
    private static Coord coord(Object raw) { if (!(raw instanceof List<?> a) || a.size()<2 || !(a.get(0) instanceof Number x) || !(a.get(1) instanceof Number y)) { validation("좌표는 [lng, lat] 숫자 배열이어야 합니다."); } List<?> a=(List<?>)raw; double lng=((Number)a.get(0)).doubleValue(), lat=((Number)a.get(1)).doubleValue(); if(!Double.isFinite(lng)||!Double.isFinite(lat)||lng < -180||lng > 180||lat < -90||lat > 90) validation("유효한 경위도 범위가 필요합니다."); return new Coord(lng, lat); }
    private static List<Coord> coords(Object raw) { if (!(raw instanceof List<?> list)) { validation("coordinates 배열이 필요합니다."); } List<Coord> out=new ArrayList<>(); for(Object x:(List<?>)raw) out.add(coord(x)); return out; }
    private static Map<String,Object> domainProperties(Map<String,Object> p) { Object data=p.get("data"); return data instanceof Map<?,?> ? copyMap(map(data)) : new LinkedHashMap<>(); }
    private static Map<String,Object> copyMap(Map<String,Object> source) { return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source); }
    private static double distance(Node a, Node b) { return meters(new Coord(a.getLng(),a.getLat()),new Coord(b.getLng(),b.getLat())); }
    private static double meters(Coord a, Coord b) { double lat=Math.toRadians((a.lat+b.lat)/2); double dx=Math.toRadians(a.lng-b.lng)*Math.cos(lat); double dy=Math.toRadians(a.lat-b.lat); return 6371000*Math.hypot(dx,dy); }
    private static String sha256(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch(Exception e) { return Base64.getEncoder().encodeToString(bytes).substring(0, 32); } }
    private record Coord(double lng,double lat) {}
    private record PointSpec(UUID editorId, Coord coord, Map<String,Object> props) {}
    private record VertexRef(UUID editorId, Long nodeId, Long ownerLayerId) {}
    private record LineSpec(UUID featureId, List<VertexRef> refs, List<Coord> coords, Map<String,Object> props) {}
}
