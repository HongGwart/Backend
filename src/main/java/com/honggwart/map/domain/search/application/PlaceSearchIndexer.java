package com.honggwart.map.domain.search.application;

import com.honggwart.map.domain.node.dao.NodeAliasRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.domain.PlaceMember;
import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.domain.search.domain.PlaceDocument;
import com.honggwart.map.domain.search.domain.PlaceTokenGenerator;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.index.AliasAction;
import org.springframework.data.elasticsearch.core.index.AliasActionParameters;
import org.springframework.data.elasticsearch.core.index.AliasActions;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Serializes full and incremental indexing across application instances. */
@Service
public class PlaceSearchIndexer {
    private static final Logger log = LoggerFactory.getLogger(PlaceSearchIndexer.class);
    private final PlaceCatalog catalog;
    private final NodeRepository nodes;
    private final NodeAliasRepository aliases;
    private final ElasticsearchOperations operations;
    private final JdbcTemplate jdbc;
    private final SearchIndexFailures failures;

    public PlaceSearchIndexer(PlaceCatalog catalog, NodeRepository nodes, NodeAliasRepository aliases,
                              ElasticsearchOperations operations, JdbcTemplate jdbc, SearchIndexFailures failures) {
        this.catalog = catalog;
        this.nodes = nodes;
        this.aliases = aliases;
        this.operations = operations;
        this.jdbc = jdbc;
        this.failures = failures;
    }

    @Transactional(readOnly = true)
    public int rebuild() {
        lock();
        Context context = context();
        List<PlaceDocument> documents = context.places().values().stream()
                .map(place -> document(place, context)).filter(Objects::nonNull).toList();
        String indexName = "places-v1-" + UUID.randomUUID();
        log.info("Building place search candidate: index={}, places={}", indexName, documents.size());
        IndexCoordinates target = IndexCoordinates.of(indexName);
        IndexOperations index = operations.indexOps(target);
        IndexOperations model = operations.indexOps(PlaceDocument.class);
        if (!index.create(model.createSettings(), model.createMapping()))
            throw new IllegalStateException("Place index creation was not acknowledged");
        // Never delete either the candidate or the previous index on failure: an alias request
        // may have succeeded remotely even if its response did not reach this process.
        if (!documents.isEmpty()) operations.save(documents, target);
        index.refresh();
        if (operations.count(Query.findAll(), PlaceDocument.class, target) != documents.size())
            throw new IllegalStateException("Place index document count mismatch");
        for (PlaceDocument document : documents) {
            PlaceDocument stored = operations.get(document.getId(), PlaceDocument.class, target);
            if (stored == null || !document.getPlaceId().equals(stored.getPlaceId())
                    || !document.getNodeId().equals(stored.getNodeId())
                    || !document.getTokens().equals(stored.getTokens()))
                throw new IllegalStateException("Place index document validation failed");
        }
        for (PlaceDocument sample : documents.stream().limit(5).toList()) {
            var probe = NativeQuery.builder().withQuery(query -> query.bool(bool -> bool
                    .filter(filter -> filter.term(term -> term.field("place_id").value(sample.getPlaceId())))
                    .must(must -> must.match(match -> match.field("tokens").query(sample.getTokens().getFirst())))))
                    .build();
            if (operations.count(probe, PlaceDocument.class, target) != 1)
                throw new IllegalStateException("Place index representative query validation failed");
        }
        AliasActions actions = new AliasActions();
        Set<String> previousIndices = available()
                ? model.getAliases(PlaceDocument.ALIAS).keySet() : Set.of();
        for (String previous : previousIndices)
            actions.add(new AliasAction.Remove(AliasActionParameters.builder()
                    .withIndices(previous).withAliases(PlaceDocument.ALIAS).build()));
        actions.add(new AliasAction.Add(AliasActionParameters.builder().withIndices(indexName)
                .withAliases(PlaceDocument.ALIAS).withIsWriteIndex(true).build()));
        if (!index.alias(actions)) throw new IllegalStateException("Place index alias switch was not acknowledged");
        log.info("Place search alias switched: previous={}, current={}, places={}", previousIndices, indexName, documents.size());
        failures.clearAll();
        return documents.size();
    }

    @Transactional(readOnly = true)
    public void update(UUID placeId) {
        lock();
        updateRelated(placeId, context());
    }

    @Transactional(readOnly = true)
    public void updateNode(long nodeId) {
        lock();
        Context context = context();
        context.places().values().stream()
                .filter(place -> place.members().stream().anyMatch(member -> member.nodeId() == nodeId))
                .map(PlaceView::id).findFirst().ifPresent(id -> updateRelated(id, context));
    }

    public boolean available() { return operations.indexOps(PlaceDocument.class).exists(); }

    private void updateRelated(UUID placeId, Context context) {
        if (!available()) throw new IllegalStateException("Place search alias is not initialized");
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(placeId);
        context.places().values().stream().filter(place -> placeId.equals(place.buildingPlaceId()))
                .map(PlaceView::id).forEach(ids::add);
        for (UUID id : ids) {
            PlaceView place = context.places().get(id);
            PlaceDocument document = place == null ? null : document(place, context);
            if (document == null) operations.delete(id.toString(), PlaceDocument.class);
            else operations.save(document);
        }
        operations.indexOps(PlaceDocument.class).refresh();
        // Clear while the index lock is still held. Clearing after unlock could erase a
        // newer failed update's retry entry.
        ids.forEach(failures::clear);
    }

    private void lock() {
        // A DB commit during rebuild waits here before indexing its final state into the
        // newly switched alias. The same lock also protects multiple service instances.
        jdbc.query("SELECT pg_advisory_xact_lock(22402421)", row -> {});
    }

    private Context context() {
        Map<UUID, PlaceView> places = catalog.all().stream()
                .collect(Collectors.toMap(PlaceView::id, place -> place, (first, ignored) -> first, LinkedHashMap::new));
        List<Long> ids = places.values().stream().flatMap(place -> place.members().stream())
                .map(PlaceMember::nodeId).distinct().toList();
        Map<Long, Node> nodeMap = ids.isEmpty() ? Map.of() : nodes.findAllById(ids).stream()
                .collect(Collectors.toMap(Node::getId, node -> node));
        Map<Long, List<String>> aliasMap = new HashMap<>();
        if (!ids.isEmpty()) aliases.findAllByNodeIdIn(ids).forEach(alias ->
                aliasMap.computeIfAbsent(alias.getNode().getId(), ignored -> new ArrayList<>()).add(alias.getAlias()));
        return new Context(places, nodeMap, aliasMap);
    }

    private PlaceDocument document(PlaceView place, Context context) {
        if (!place.searchable() || !"ACTIVE".equals(place.status())) return null;
        PlaceMember representative = place.members().stream()
                .filter(member -> Objects.equals(member.nodeId(), place.legacyNodeId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Searchable place has no stable legacy node"));
        List<String> memberAliases = memberAliases(place, context);
        List<String> buildingNames = new ArrayList<>();
        PlaceView building = context.places().get(place.buildingPlaceId());
        if (building != null) {
            buildingNames.add(building.displayName());
            buildingNames.addAll(building.aliases());
            buildingNames.addAll(memberAliases(building, context));
        }
        List<String> tokens = PlaceTokenGenerator.generate(place, memberAliases, buildingNames);
        if (tokens.isEmpty()) throw new IllegalStateException("Searchable place has no searchable names");
        return PlaceDocument.builder().id(place.id().toString()).placeId(place.id().toString())
                .nodeId(place.legacyNodeId()).nodeType(representative.nodeType()).placeKind(place.kind())
                .displayName(place.displayName()).entranceCount((int) place.members().stream().filter(PlaceMember::access).count())
                .tokens(tokens).ngramTokens(tokens)
                .category(catalog.facility(place.id()).map(facility -> facility.category()).orElse(null))
                .build();
    }

    private List<String> memberAliases(PlaceView place, Context context) {
        List<String> values = new ArrayList<>();
        for (PlaceMember member : place.members()) {
            values.addAll(context.aliases().getOrDefault(member.nodeId(), List.of()));
            Node node = context.nodes().get(member.nodeId());
            // Preserve historical room/building names as aliases, never infer membership from them.
            if (node != null && (node.getRoomNumber() != null || "BUILDING_ANCHOR".equals(member.role()))) {
                values.add(node.getName());
                values.add(node.getDisplayName());
            }
        }
        return values;
    }

    private record Context(Map<UUID, PlaceView> places, Map<Long, Node> nodes, Map<Long, List<String>> aliases) {}
}
