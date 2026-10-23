package com.honggwart.map.domain.layer.application;

import static com.honggwart.map.domain.layer.dto.GraphTransferDtos.*;

import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.layer.dao.MapLayerRepository;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Transfers ownership, never copies graph objects. The preview fingerprint also covers
 * unowned objects, which do not have a layer revision to protect them.
 */
@Service
public class GraphTransferService {
    private final NodeRepository nodes;
    private final EdgeRepository edges;
    private final MapLayerRepository layers;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;
    private final PlaceCommands places;
    private final PlaceCatalog placeCatalog;

    public GraphTransferService(NodeRepository nodes, EdgeRepository edges, MapLayerRepository layers,
                                EntityManager entityManager, ApplicationEventPublisher events, ObjectMapper json,
                                PlaceCommands places, PlaceCatalog placeCatalog) {
        this.nodes = nodes; this.edges = edges; this.layers = layers;
        this.entityManager = entityManager; this.events = events; this.json = json;
        this.places = places; this.placeCatalog = placeCatalog;
    }

    @Transactional(readOnly = true)
    public Candidates candidates(Long layerId) {
        if (layerId != null) findLayer(layerId);
        List<NodeCandidate> ns = nodes.findAllTraversable().stream()
                .filter(n -> Objects.equals(owner(n.getLayer()), layerId))
                .sorted(Comparator.comparing(Node::getId)).map(this::candidate).toList();
        List<EdgeCandidate> es = edges.findAllWithNodes().stream()
                .filter(e -> Objects.equals(owner(e.getLayer()), layerId))
                .sorted(Comparator.comparing(Edge::getId)).map(this::candidate).toList();
        return new Candidates(ns, es);
    }

    @Transactional(readOnly = true)
    public Preview preview(Request request) {
        Plan plan = plan(request);
        verifyRevisions(request, plan, false);
        return response(plan, Map.of());
    }

    @Transactional
    public Preview execute(Request request) {
        if (request.previewToken() == null || request.previewToken().isBlank())
            invalid("이전 미리보기를 먼저 확인하세요.");
        Plan initial = plan(request);
        // Every writer of managed data locks layers first, in this same order.
        for (Long id : initial.revisions.keySet()) {
            MapLayer layer = layers.findLockedById(id)
                    .orElseThrow(() -> new CustomException(ErrorCode.LAYER_CONFLICT));
            entityManager.refresh(layer);
        }
        // Unowned admin writes lock these endpoint rows too. Refresh after obtaining
        // the lock so a concurrent adoption cannot be overwritten by a stale entity.
        for (Long id : initial.allNodeIds) {
            Node node = entityManager.find(Node.class, id, LockModeType.PESSIMISTIC_WRITE);
            if (node == null) conflict();
            entityManager.refresh(node);
        }
        for (Edge edge : initial.movingEdges) {
            Edge locked = entityManager.find(Edge.class, edge.getId(), LockModeType.PESSIMISTIC_WRITE);
            if (locked == null) conflict();
            entityManager.refresh(locked);
        }
        Plan current = plan(request);
        if (!initial.revisions.keySet().equals(current.revisions.keySet())) conflict();
        verifyRevisions(request, current, true);
        if (!MessageDigest.isEqual(current.token.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                request.previewToken().getBytes(java.nio.charset.StandardCharsets.UTF_8))) conflict();

        Preview reviewed = response(current, Map.of());
        // Remember original chain membership before changing owner. A partially moved
        // chain must never reconnect its separated segments into a fictitious shortcut.
        List<Edge> allEdges = edges.findAllWithNodes();
        Set<ChainKey> touched = current.movingEdges.stream().map(this::chainKey).collect(Collectors.toSet());
        Map<Long,ChainKey> originalChains = allEdges.stream().filter(e -> touched.contains(chainKey(e)))
                .collect(Collectors.toMap(Edge::getId, this::chainKey));
        Set<UUID> existingEditors = nodes.findAllByLayerIdOrderById(current.target.getId()).stream()
                .filter(n -> !current.selectedNodeIds.contains(n.getId())).map(Node::getEditorId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        for (Node node : current.movingNodes) {
            if (node.getEditorId() != null && !existingEditors.add(node.getEditorId()))
                invalid("대상 레이어에 같은 editorId가 있습니다. 기존 노드 ID를 확인하세요: " + node.getId());
            node.setLayer(current.target);
            node.setParentNode(null); node.setFloor("0"); node.setFloorOrder(0);
            if (node.getEditorId() == null) node.setEditorId(UUID.randomUUID());
        }
        for (Edge edge : current.movingEdges) {
            edge.setLayer(current.target);
            if (edge.getEditorId() == null) edge.setEditorId(UUID.randomUUID());
        }
        regroup(allEdges, originalChains);
        nodes.saveAll(current.movingNodes);
        edges.saveAll(allEdges.stream().filter(e -> originalChains.containsKey(e.getId())).toList());
        Map<Long,Long> updated = new LinkedHashMap<>();
        for (Long id : current.revisions.keySet()) {
            MapLayer layer = findLayer(id);
            layer.setRevision(layer.getRevision() + 1);
            updated.put(id, layer.getRevision());
        }
        nodes.flush(); edges.flush(); layers.flush();
        places.nodesSaved(current.movingNodes.stream().map(Node::getId).toList());
        current.movingNodes.forEach(n -> events.publishEvent(new NodePersistedEvent(n.getId())));
        events.publishEvent(new GraphChangedEvent());
        return new Preview(reviewed.targetLayerId(), reviewed.nodeIds(), reviewed.edgeIds(),
                reviewed.retainedNodeIds(), reviewed.affectedLayerIds(), reviewed.expectedRevisions(),
                reviewed.previewToken(), reviewed.nodeCount(), reviewed.edgeCount(),
                reviewed.locationsChanged(), updated);
    }

    private Plan plan(Request request) {
        MapLayer target = findLayer(request.targetLayerId());
        if (target.getKind() != LayerKind.SHARED_PATHS) invalid("이전 대상은 공용 경로 레이어여야 합니다.");
        Set<Long> selectedNodes = identifiers(request.nodeIds(), "nodeIds");
        Set<Long> selectedEdges = identifiers(request.edgeIds(), "edgeIds");
        if (selectedNodes.isEmpty() && selectedEdges.isEmpty()) invalid("이전할 노드 또는 간선을 선택하세요.");
        List<Node> movingNodes = nodes.findAllById(selectedNodes).stream().sorted(Comparator.comparing(Node::getId)).toList();
        if (movingNodes.size() != selectedNodes.size()) invalid("선택한 노드 중 존재하지 않는 노드가 있습니다.");
        if (movingNodes.stream().anyMatch(n -> n.getNodeType() == NodeType.SYMBOLIC))
            invalid("건물 상징 노드는 공용 경로로 이전할 수 없습니다.");
        for (Node node : movingNodes) places.validateNodeChange(node, node.getName(), node.getNodeType(),
                null, "0", 0, node.getRoomNumber(), node.isSearchable());
        List<Edge> allEdges = edges.findAllWithNodes();
        Set<Long> foundEdges = allEdges.stream().map(Edge::getId).collect(Collectors.toSet());
        if (!foundEdges.containsAll(selectedEdges)) invalid("선택한 간선 중 존재하지 않는 간선이 있습니다.");
        List<Edge> movingEdges = allEdges.stream().filter(e -> selectedEdges.contains(e.getId())
                || selectedNodes.contains(e.getFromNode().getId()) || selectedNodes.contains(e.getToNode().getId()))
                .sorted(Comparator.comparing(Edge::getId)).toList();
        TreeMap<Long,Node> affectedNodes = new TreeMap<>();
        movingNodes.forEach(n -> affectedNodes.put(n.getId(), n));
        for (Edge edge : movingEdges) {
            affectedNodes.put(edge.getFromNode().getId(), edge.getFromNode());
            affectedNodes.put(edge.getToNode().getId(), edge.getToNode());
        }
        for (Node node : affectedNodes.values()) {
            if (!selectedNodes.contains(node.getId()) && node.getLayer() == null)
                invalid("레이어 없는 끝점도 이전 대상으로 선택하세요: " + node.getId());
        }
        TreeMap<Long,Long> revisions = new TreeMap<>();
        addRevision(revisions, target);
        affectedNodes.values().forEach(n -> addRevision(revisions, n.getLayer()));
        movingEdges.forEach(e -> addRevision(revisions, e.getLayer()));
        List<Long> retained = affectedNodes.keySet().stream().filter(id -> !selectedNodes.contains(id)).toList();
        List<LocationChange> changes = movingNodes.stream()
                .map(n -> new LocationChange(n.getId(), location(n), new Location(null, "0", 0))).toList();
        String token = fingerprint(target.getId(), movingNodes, movingEdges, affectedNodes.values(), revisions);
        return new Plan(target, selectedNodes, movingNodes, movingEdges, retained,
                new ArrayList<>(affectedNodes.keySet()), revisions, changes, token);
    }

    private void verifyRevisions(Request request, Plan plan, boolean required) {
        Map<Long,Long> expected = request.expectedRevisions();
        if (required && (expected == null || !expected.keySet().containsAll(plan.revisions.keySet()))) conflict();
        if (expected != null) for (var entry : expected.entrySet()) {
            if (plan.revisions.containsKey(entry.getKey()) && !Objects.equals(plan.revisions.get(entry.getKey()), entry.getValue())) conflict();
        }
    }

    private Preview response(Plan plan, Map<Long,Long> updated) {
        return new Preview(plan.target.getId(), plan.movingNodes.stream().map(Node::getId).toList(),
                plan.movingEdges.stream().map(Edge::getId).toList(), plan.retainedIds,
                new ArrayList<>(plan.revisions.keySet()), plan.revisions, plan.token,
                plan.movingNodes.size(), plan.movingEdges.size(), plan.locationChanges, updated);
    }

    private void regroup(List<Edge> allEdges, Map<Long,ChainKey> originals) {
        Map<DestinationChain,List<Edge>> groups = new LinkedHashMap<>();
        for (Edge edge : allEdges) if (originals.containsKey(edge.getId())) {
            var key = new DestinationChain(owner(edge.getLayer()), originals.get(edge.getId()));
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(edge);
        }
        for (List<Edge> group : groups.values()) {
            group.sort(Comparator.comparing((Edge e) -> Optional.ofNullable(e.getEditorSegmentIndex()).orElse(0))
                    .thenComparing(Edge::getId));
            Edge previous = null;
            Integer previousOriginalIndex = null;
            UUID feature = null;
            int nextIndex = 0;
            for (Edge edge : group) {
                Integer originalIndex = edge.getEditorSegmentIndex();
                if (previous == null || originalIndex == null || previousOriginalIndex == null
                        || originalIndex != previousOriginalIndex + 1
                        || !previous.getToNode().getId().equals(edge.getFromNode().getId())
                        || !sameAttributes(previous, edge)) {
                    feature = UUID.randomUUID(); nextIndex = 0;
                }
                edge.setEditorFeatureId(feature); edge.setEditorSegmentIndex(nextIndex++);
                previous = edge; previousOriginalIndex = originalIndex;
            }
        }
    }

    private boolean sameAttributes(Edge a, Edge b) {
        return a.getEdgeType() == b.getEdgeType() && a.isIndoor() == b.isIndoor()
                && a.isBidirectional() == b.isBidirectional() && a.getWeightMode() == b.getWeightMode()
                && Objects.equals(a.getProperties(), b.getProperties());
    }

    private String fingerprint(long target, List<Node> selected, List<Edge> selectedEdges,
                               Collection<Node> endpoints, Map<Long,Long> revisions) {
        Map<String,Object> state = new TreeMap<>();
        state.put("target", target); state.put("selectedNodes", selected.stream().map(Node::getId).toList());
        state.put("revisions", new TreeMap<>(revisions));
        state.put("nodes", endpoints.stream().map(n -> Arrays.asList(n.getId(), owner(n.getLayer()),
                n.getEditorId(), n.getParentNode() == null ? null : n.getParentNode().getId(), n.getFloor(),
                n.getFloorOrder(), n.getLng(), n.getLat(), n.getName(), n.getNodeType(), n.isSearchable(),
                n.getRoomNumber(), canonical(n.getProperties()), persistedTimestamp(n.getUpdatedAt()))).toList());
        state.put("edges", selectedEdges.stream().map(e -> Arrays.asList(e.getId(), owner(e.getLayer()),
                e.getFromNode().getId(), e.getToNode().getId(), e.getEditorFeatureId(), e.getEditorSegmentIndex(),
                e.getWeight(), e.getWeightMode(), e.getEdgeType(), e.isIndoor(), e.isBidirectional(),
                canonical(e.getProperties()), persistedTimestamp(e.getUpdatedAt()))).toList());
        Set<Long> endpointIds = endpoints.stream().map(Node::getId).collect(Collectors.toSet());
        state.put("places", placeCatalog.all().stream()
                .filter(place -> place.members().stream().anyMatch(member -> endpointIds.contains(member.nodeId())))
                .map(place -> Arrays.asList(place.id(), place.version(), place.status(), place.legacyNodeId(),
                        place.members().stream().map(member -> Arrays.asList(member.nodeId(), member.role(), member.primary())).toList()))
                .toList());
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(state))); }
        catch (Exception e) { throw new IllegalStateException("이전 미리보기 서명을 만들 수 없습니다.", e); }
    }

    private LocalDateTime persistedTimestamp(LocalDateTime value) {
        // PostgreSQL/JDBC rounds TIMESTAMP to microseconds. Match that precision before
        // hashing so refreshing a nanosecond audit time cannot invalidate an unchanged preview.
        return value == null ? null : value.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private Object canonical(Object value) {
        if (value instanceof Map<?,?> map) {
            Map<String,Object> sorted = new TreeMap<>();
            map.forEach((key, item) -> sorted.put(String.valueOf(key), canonical(item))); return sorted;
        }
        if (value instanceof List<?> list) return list.stream().map(this::canonical).toList();
        return value;
    }

    private Set<Long> identifiers(List<Long> values, String field) {
        if (values == null || values.stream().anyMatch(id -> id == null || id <= 0)) invalid(field + "에는 양수 ID 배열이 필요합니다.");
        Set<Long> result = new TreeSet<>(values);
        if (result.size() != values.size()) invalid(field + "에 중복 ID가 있습니다.");
        return result;
    }
    private MapLayer findLayer(long id) { return layers.findById(id).orElseThrow(() -> new CustomException(ErrorCode.LAYER_NOT_FOUND)); }
    private static Long owner(MapLayer layer) { return layer == null ? null : layer.getId(); }
    private void addRevision(Map<Long,Long> revisions, MapLayer layer) { if (layer != null) revisions.put(layer.getId(), layer.getRevision()); }
    private Location location(Node n) { return new Location(n.getParentNode() == null ? null : n.getParentNode().getId(), n.getFloor(), n.getFloorOrder()); }
    private NodeCandidate candidate(Node n) { return new NodeCandidate(n.getId(), owner(n.getLayer()), n.getName(), n.getNodeType().name(), n.getLng(), n.getLat(), location(n)); }
    private EdgeCandidate candidate(Edge e) { return new EdgeCandidate(e.getId(), owner(e.getLayer()), e.getFromNode().getId(), e.getToNode().getId(), e.getEdgeType().name(), e.isIndoor(), e.getWeight()); }
    private ChainKey chainKey(Edge edge) { return new ChainKey(owner(edge.getLayer()), edge.getEditorFeatureId() == null ? "edge:"+edge.getId() : edge.getEditorFeatureId().toString()); }
    private static void invalid(String message) { throw new CustomException(ErrorCode.LAYER_VALIDATION, message); }
    private static void conflict() { throw new CustomException(ErrorCode.LAYER_CONFLICT, "미리보기 이후 데이터가 변경되었습니다. 이전 미리보기를 다시 확인하세요."); }
    private record ChainKey(Long ownerId, String featureId) {}
    private record DestinationChain(Long ownerId, ChainKey original) {}
    private record Plan(MapLayer target, Set<Long> selectedNodeIds, List<Node> movingNodes,
                        List<Edge> movingEdges, List<Long> retainedIds, List<Long> allNodeIds,
                        TreeMap<Long,Long> revisions, List<LocationChange> locationChanges, String token) {}
}
