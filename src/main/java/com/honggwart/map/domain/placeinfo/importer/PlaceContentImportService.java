package com.honggwart.map.domain.placeinfo.importer;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.sql.DataSource;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.honggwart.map.domain.placeinfo.importer.ImportReport.Issue;
import com.honggwart.map.domain.placeinfo.importer.PlaceContentDocument.BuildingContent;
import com.honggwart.map.domain.placeinfo.importer.PlaceContentDocument.FacilityContent;

/**
 * Atomic, explicitly bound content import. There is deliberately no Spring Boot
 * context, graph mutation, Flyway migration, Elasticsearch or routing dependency.
 */
public final class PlaceContentImportService {
    private final NamedParameterJdbcTemplate jdbc;
    private final DataSourceTransactionManager transactions;

    public PlaceContentImportService(DataSource dataSource) {
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
    }

    public ImportReport importContent(PlaceContentDocument document, BuildingBindings bindings, boolean apply) {
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        transaction.setReadOnly(!apply);
        return transaction.execute(status -> evaluate(document, bindings, apply));
    }

    private ImportReport evaluate(PlaceContentDocument document, BuildingBindings bindings, boolean apply) {
        Review review = new Review();
        if (!schemaReady()) {
            review.error("schema", "SCHEMA_NOT_READY", "Apply the application's V8 migration before importing content; this command never runs migrations.");
            return review.report(false);
        }
        if (document == null) {
            review.error("source", "INVALID_SOURCE", "A source object is required.");
            return review.report(false);
        }
        validateSource(document, review);
        if (bindings == null || bindings.buildings() == null) {
            review.error("bindings", "INVALID_BINDINGS", "An explicit buildings binding object is required.");
            return review.report(false);
        }

        Map<String, Long> normalizedBindings = normalizeBindings(bindings, review);
        Map<Long, Map<String, Object>> nodes = indexed("SELECT id, name, node_type, parent_node_id, floor, properties->>'buildingCode' AS building_code_hint FROM node", "id");
        // Lock graph identities first, then facilities, then content. No layer lock
        // is acquired, so the importer never inverts the graph writer's layer->node order.
        // A row changed after this serializable snapshot causes a rollback on locking.
        if (apply) lockGraphTargets(document, normalizedBindings, nodes);
        Map<Long, List<String>> aliases = new HashMap<>();
        jdbc.queryForList("SELECT node_id, alias FROM node_alias", Map.of()).forEach(row ->
                aliases.computeIfAbsent(number(row, "node_id"), ignored -> new ArrayList<>()).add(string(row, "alias")));
        Map<Long, Map<String, Object>> buildings = indexed("SELECT * FROM building_profile" + (apply ? " FOR UPDATE" : ""), "building_node_id");
        Map<Long, Map<String, Object>> profiles = indexed("SELECT * FROM facility_profile" + (apply ? " FOR UPDATE" : ""), "facility_id");
        Map<Long, Map<String, Object>> facilities = indexed("SELECT * FROM facility", "id");
        // V9-mapped facilities use the canonical profile as their only content source.
        // Unmapped legacy facilities retain the V8 contract during staged rollout.
        if(Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('place_facility_profile') is not null",Map.of(),Boolean.class))) {
            jdbc.queryForList("""
                select p.*,f.id as facility_id,p.place_id as canonical_place_id from facility f
                  join place_facility_profile p on p.place_id=f.place_id
                """+(apply?" for update of p":""),Map.of()).forEach(row->profiles.put(number(row,"facility_id"),row));
        }

        Map<String, String> sourceNames = new LinkedHashMap<>();
        for (BuildingContent content : list(document.buildings())) {
            if (content != null && content.buildingCode() != null) {
                sourceNames.put(normalizeCode(content.buildingCode()), content.buildingName());
            }
        }
        Set<String> requiredCodes = new LinkedHashSet<>(sourceNames.keySet());
        for (FacilityContent content : list(document.facilities())) {
            if (content != null && content.buildingCode() != null) requiredCodes.add(normalizeCode(content.buildingCode()));
        }
        Set<Long> knownBuildings = new HashSet<>(buildings.keySet());
        sourceNames.keySet().forEach(code -> {
            Long id = normalizedBindings.get(code);
            if (id != null && id > 0) knownBuildings.add(id);
        });
        Map<String, Long> verifiedBindings = new LinkedHashMap<>();
        for (String code : requiredCodes) {
            Long id = verifyBuilding(code, sourceNames.get(code), normalizedBindings.get(code), nodes, aliases, buildings, facilities, knownBuildings, review);
            if (id != null) verifiedBindings.put(code, id);
        }

        Set<String> sourceKeys = new HashSet<>();
        Set<String> buildingCodes = new HashSet<>();
        for (BuildingContent content : list(document.buildings())) {
            reviewBuilding(document, content, verifiedBindings, buildings, profiles, sourceKeys, buildingCodes, review);
        }
        Set<Long> suppliedFacilityIds = new HashSet<>();
        for (FacilityContent content : list(document.facilities())) {
            reviewFacility(document, content, verifiedBindings, nodes, facilities, profiles, buildings,
                    knownBuildings, sourceKeys, suppliedFacilityIds, review);
        }

        // A single rejected row prevents every write in the source file.
        if (!review.errors.isEmpty()) return review.report(false);
        if (apply) for (Change change : review.changes) {
            write(change);
            if(change.table().equals("place_facility_profile")) {
                // The standalone importer has no Spring event bus. Queue durable cache invalidation.
                jdbc.update("""
                    insert into search_index_failure(place_id,last_error) values(:id,'Content import requires refresh')
                    on conflict(place_id) do update set last_error=excluded.last_error,updated_at=now()
                    """,Map.of("id",change.id()));
                jdbc.update("update place set version=version+1,updated_at=now() where id=:id",Map.of("id",change.id()));
            }
        }
        return review.report(apply);
    }

    private boolean schemaReady() {
        Boolean tablesPresent = jdbc.queryForObject("""
                SELECT to_regclass('building_profile') IS NOT NULL
                   AND to_regclass('facility_profile') IS NOT NULL
                   AND to_regclass('flyway_schema_history') IS NOT NULL
                """, Map.of(), Boolean.class);
        return Boolean.TRUE.equals(tablesPresent) && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version='8' AND success)", Map.of(), Boolean.class));
    }

    private void validateSource(PlaceContentDocument source, Review review) {
        required(source.sourceVersion(), 100, "source", "sourceVersion", review);
        required(source.sourceUrl(), 4000, "source", "sourceUrl", review);
        if (source.sourceUrl() != null) {
            try {
                URI uri = URI.create(source.sourceUrl());
                if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null || uri.getUserInfo() != null) throw new IllegalArgumentException();
            } catch (IllegalArgumentException exception) {
                review.error("source", "INVALID_SOURCE_URL", "sourceUrl must be an absolute HTTP(S) URL without credentials.");
            }
        }
        if (list(source.buildings()).isEmpty() && list(source.facilities()).isEmpty()) {
            review.error("source", "EMPTY_SOURCE", "At least one building or facility record is required.");
        }
    }

    private Map<String, Long> normalizeBindings(BuildingBindings bindings, Review review) {
        Map<String, Long> result = new LinkedHashMap<>();
        Set<Long> targets = new HashSet<>();
        bindings.buildings().forEach((rawCode, id) -> {
            String code = normalizeCode(rawCode);
            validateCode(code, "bindings", review);
            if (code.isBlank() || result.containsKey(code)) {
                review.error("bindings", "DUPLICATE_BUILDING_CODE", "Binding codes must be nonblank and unique after normalization.");
            } else {
                result.put(code, id);
                if (id != null && !targets.add(id)) review.error("bindings:" + code, "DUPLICATE_BUILDING_TARGET", "Two building codes cannot bind the same node.");
            }
        });
        return result;
    }

    private Long verifyBuilding(String code, String sourceName, Long boundId,
            Map<Long, Map<String, Object>> nodes, Map<Long, List<String>> aliases,
            Map<Long, Map<String, Object>> buildings, Map<Long, Map<String, Object>> facilities,
            Set<Long> knownBuildings, Review review) {
        String record = "binding:" + code;
        validateCode(code, record, review);
        if (boundId == null || boundId <= 0) {
            review.error(record, "UNRESOLVED_BUILDING", "A reviewed positive building node ID is required.");
            return null;
        }
        Map<String, Object> node = nodes.get(boundId);
        if (node == null || !"SYMBOLIC".equals(string(node, "node_type"))) {
            review.error(record, "INVALID_BUILDING_NODE", "The bound node must exist and have nodeType SYMBOLIC.");
            return null;
        }
        Set<Long> candidates = new LinkedHashSet<>();
        Set<Long> nameCandidates = new LinkedHashSet<>();
        nodes.forEach((id, candidate) -> {
            if (!"SYMBOLIC".equals(string(candidate, "node_type"))) return;
            List<String> names = new ArrayList<>(aliases.getOrDefault(id, List.of()));
            names.add(string(candidate, "name"));
            names.add(string(candidate, "building_code_hint"));
            if (names.stream().anyMatch(name -> code.equals(normalizeCode(name)))) candidates.add(id);
            if (sourceName != null && !sourceName.isBlank()
                    && names.stream().anyMatch(name -> normalizeName(sourceName).equals(normalizeName(name)))) nameCandidates.add(id);
        });
        // A previously reviewed profile remains a code identity for later
        // facilities-only imports, including buildings originally matched by
        // their official name without a code in graph properties or aliases.
        buildings.forEach((id, profile) -> {
            if (code.equals(string(profile, "building_code"))) candidates.add(id);
        });
        // Official names can be shared (A/B/C/D are all 인문사회관).
        // Exact code identity wins; official-name fallback is used only without a code match.
        if (candidates.isEmpty()) candidates.addAll(nameCandidates);
        if (candidates.size() != 1 || !candidates.contains(boundId)) {
            review.error(record, "AMBIGUOUS_BUILDING", "Exact normalized code/name/alias matching must yield only the explicitly bound SYMBOLIC node; candidates=" + candidates);
            return null;
        }
        String codeHint = string(node, "building_code_hint");
        if (codeHint != null && !codeHint.isBlank() && !code.equals(normalizeCode(codeHint))) {
            review.error(record, "BUILDING_CODE_CONFLICT", "The node's buildingCode contradicts the source code.");
            return null;
        }
        String nameCode = normalizeCode(string(node, "name"));
        if (nameCode.matches("[A-Z][A-Z0-9]{0,19}") && !code.equals(nameCode)) {
            review.error(record, "BUILDING_CODE_CONFLICT", "The node's explicit code-like name contradicts the source/profile code.");
            return null;
        }
        if (facilities.values().stream().anyMatch(f -> number(f, "node_id") == boundId)) {
            review.error(record, "BUILDING_FACILITY_CONFLICT", "A facility node cannot also be bound as a building profile.");
            return null;
        }
        if (!belongsTo(boundId, boundId, nodes, knownBuildings)) {
            review.error(record, "INVALID_BUILDING_ANCESTRY", "The complete parent chain must be acyclic, at most 100 levels deep, and contain exactly this one registered/source building.");
            return null;
        }
        for (Map<String, Object> existing : buildings.values()) {
            if ((code.equals(string(existing, "building_code")) && number(existing, "building_node_id") != boundId)
                    || (number(existing, "building_node_id") == boundId && !code.equals(string(existing, "building_code")))) {
                review.error(record, "BUILDING_PROFILE_CONFLICT", "An existing building profile uses a different code/node binding.");
                return null;
            }
        }
        return boundId;
    }

    private void reviewBuilding(PlaceContentDocument source, BuildingContent content, Map<String, Long> bindings,
            Map<Long, Map<String, Object>> buildings, Map<Long, Map<String, Object>> facilities,
            Set<String> sourceKeys, Set<String> codes, Review review) {
        if (content == null) { review.error("buildings", "INVALID_RECORD", "Null records are not supported."); return; }
        int before = review.errors.size();
        String code = normalizeCode(content.buildingCode());
        String record = "building:" + code;
        required(code, 20, record, "buildingCode", review);
        validateCode(code, record, review);
        required(content.buildingName(), 200, record, "buildingName", review);
        if (!codes.add(code)) review.error(record, "DUPLICATE_BUILDING_CODE", "A building code may occur only once in the source.");
        String key = content.sourceRecordKey() == null ? record : content.sourceRecordKey();
        validateKey(key, record, sourceKeys, review);
        validateText(content.introduction(), content.clearIntroduction(), content.operatingHoursText(), record, review);
        optional(content.mainEntranceText(), 20000, record, "mainEntranceText", review);
        Long id = bindings.get(code);
        if (id == null) return;
        Map<String, Object> existing = buildings.get(id);
        if ((existing != null && !key.equals(string(existing, "source_record_key")))
                || buildings.values().stream().anyMatch(p -> key.equals(string(p, "source_record_key")) && number(p, "building_node_id") != id)
                || facilities.values().stream().anyMatch(p -> key.equals(string(p, "source_record_key")))) {
            review.error(record, "SOURCE_RECORD_CONFLICT", "The source record key is already bound to a different record or target.");
        }
        if (review.errors.size() != before) return;
        Map<String, Object> values = common(source, key);
        values.put("building_code", code);
        values.put("building_name", content.buildingName().trim());
        values.put("introduction", introduction(content.introduction(), content.clearIntroduction(), existing));
        values.put("main_entrance_text", preserved(content.mainEntranceText(), existing, "main_entrance_text"));
        values.put("operating_hours_text", preserved(content.operatingHoursText(), existing, "operating_hours_text"));
        values.put("facility_inventory_complete", content.facilityInventoryComplete() != null
                ? content.facilityInventoryComplete() : existing == null ? false : existing.get("facility_inventory_complete"));
        missingIntroduction(values, record, review);
        review.add("building_profile", "building_node_id", id, existing, values);
    }

    private void reviewFacility(PlaceContentDocument source, FacilityContent content, Map<String, Long> bindings,
            Map<Long, Map<String, Object>> nodes, Map<Long, Map<String, Object>> facilities,
            Map<Long, Map<String, Object>> profiles, Map<Long, Map<String, Object>> buildings,
            Set<Long> knownBuildings, Set<String> sourceKeys, Set<Long> suppliedIds, Review review) {
        if (content == null) { review.error("facilities", "INVALID_RECORD", "Null records are not supported."); return; }
        int before = review.errors.size();
        String record = "facility:" + content.sourceRecordKey();
        validateKey(content.sourceRecordKey(), record, sourceKeys, review);
        required(content.buildingCode(), 20, record, "buildingCode", review);
        validateCode(normalizeCode(content.buildingCode()), record, review);
        required(content.floor(), 20, record, "floor", review);
        required(content.category(), 32, record, "category", review);
        validateText(content.introduction(), content.clearIntroduction(), content.operatingHoursText(), record, review);
        if (list(content.targetNodeIds()).isEmpty()) review.error(record, "UNRESOLVED_FACILITY", "Explicit targetNodeIds are required; this importer never creates facilities or graph nodes.");
        Long buildingId = bindings.get(normalizeCode(content.buildingCode()));
        Set<Long> targetNodes = new LinkedHashSet<>();
        Set<Long> targetFacilities = new LinkedHashSet<>();
        for (Long nodeId : list(content.targetNodeIds())) {
            if (nodeId == null || nodeId <= 0 || !targetNodes.add(nodeId)) {
                review.error(record, "INVALID_FACILITY_TARGET", "targetNodeIds must contain unique positive IDs."); continue;
            }
            Map<String, Object> node = nodes.get(nodeId);
            if (node == null || !Set.of("POI", "ENTRANCE", "SYMBOLIC").contains(string(node, "node_type"))
                    || Objects.equals(nodeId, buildingId) || buildings.containsKey(nodeId)) {
                review.error(record, "INVALID_FACILITY_NODE", "Each facility target must be an existing POI, ENTRANCE or non-building SYMBOLIC node."); continue;
            }
            if (!Objects.equals(content.floor() == null ? null : content.floor().trim(), string(node, "floor"))
                    || buildingId == null || !belongsTo(nodeId, buildingId, nodes, knownBuildings)) {
                review.error(record, "FACILITY_LOCATION_MISMATCH", "The facility's exact floor and parent-chain building must match the source."); continue;
            }
            List<Map<String, Object>> matches = facilities.values().stream().filter(f -> number(f, "node_id") == nodeId).toList();
            if (matches.size() != 1) {
                review.error(record, "FACILITY_NOT_REGISTERED", "Every target node must already have exactly one facility row; use the existing admin facility API first."); continue;
            }
            Map<String, Object> facility = matches.getFirst();
            if (!Boolean.TRUE.equals(facility.get("on_campus")) || !Objects.equals(content.category(), string(facility, "category"))) {
                review.error(record, "FACILITY_CATEGORY_MISMATCH", "The registered facility must be on campus and its category must exactly match the source."); continue;
            }
            long facilityId = number(facility, "id");
            if (!suppliedIds.add(facilityId)) review.error(record, "DUPLICATE_FACILITY_TARGET", "A facility cannot appear under more than one source record.");
            targetFacilities.add(facilityId);
        }
        if (content.sourceRecordKey() != null) {
            Set<Long> oldTargets = new LinkedHashSet<>();
            profiles.forEach((id, profile) -> { if (content.sourceRecordKey().equals(string(profile, "source_record_key"))) oldTargets.add(id); });
            if (!oldTargets.isEmpty() && !oldTargets.equals(targetFacilities)) {
                review.error(record, "SOURCE_TARGET_SET_CHANGED", "An existing source record must update its complete, unchanged facility target set; review any reassignment separately.");
            }
            if (buildings.values().stream().anyMatch(p -> content.sourceRecordKey().equals(string(p, "source_record_key")))) {
                review.error(record, "SOURCE_RECORD_CONFLICT", "The source record key is already used by a building.");
            }
            for (Long id : targetFacilities) {
                Map<String, Object> existing = profiles.get(id);
                if (existing != null && string(existing,"source_record_key") != null && !content.sourceRecordKey().equals(string(existing, "source_record_key"))) {
                    review.error(record, "SOURCE_RECORD_CONFLICT", "A facility profile is already bound to a different source record.");
                }
            }
        }
        if (buildingId == null || review.errors.size() != before) return;
        Set<Object> introductions = new HashSet<>();
        Set<Object> hours = new HashSet<>();
        List<Change> changes = new ArrayList<>();
        for (Long id : targetFacilities) {
            Map<String, Object> existing = profiles.get(id);
            Map<String, Object> values = common(source, content.sourceRecordKey());
            values.put("introduction", introduction(content.introduction(), content.clearIntroduction(), existing));
            values.put("operating_hours_text", preserved(content.operatingHoursText(), existing, "operating_hours_text"));
            introductions.add(values.get("introduction"));
            hours.add(values.get("operating_hours_text"));
            Object canonical = existing == null ? null : existing.get("canonical_place_id");
            changes.add(canonical == null ? new Change("facility_profile", "facility_id", id, existing, values)
                : new Change("place_facility_profile", "place_id", canonical, existing, values));
        }
        if (introductions.size() > 1 || hours.size() > 1) {
            review.error(record, "INCONSISTENT_SOURCE_GROUP", "All doors of one source facility must resolve to identical introduction and operating-hours text; supply reviewed text for the complete group.");
            return;
        }
        if (introductions.contains(null)) review.warnings.add(new Issue(record, "INTRODUCTION_MISSING", "No source-backed introduction is available; null is retained."));
        changes.forEach(review::add);
    }

    private boolean belongsTo(long nodeId, long buildingId, Map<Long, Map<String, Object>> nodes, Set<Long> knownBuildings) {
        Set<Long> seen = new HashSet<>();
        Set<Long> foundBuildings = new HashSet<>();
        Long current = nodeId;
        int depth = 0;
        while (current != null) {
            if (!seen.add(current) || depth++ > 100) return false;
            Map<String, Object> node = nodes.get(current);
            if (node == null) return false;
            if (knownBuildings.contains(current)) foundBuildings.add(current);
            current = nullableNumber(node.get("parent_node_id"));
        }
        return foundBuildings.equals(Set.of(buildingId));
    }

    private void lockGraphTargets(PlaceContentDocument source, Map<String, Long> bindings, Map<Long, Map<String, Object>> nodes) {
        Set<Long> targets = new HashSet<>();
        bindings.values().stream().filter(Objects::nonNull).filter(id -> id > 0).forEach(targets::add);
        // Code/alias identity candidates are also held stable during an apply.
        nodes.forEach((id, node) -> { if ("SYMBOLIC".equals(string(node, "node_type"))) targets.add(id); });
        for (FacilityContent facility : list(source.facilities())) {
            if (facility != null) list(facility.targetNodeIds()).stream().filter(Objects::nonNull).filter(id -> id > 0).forEach(targets::add);
        }
        Set<Long> lockedIds = new HashSet<>();
        for (Long target : targets) {
            Long current = target;
            int depth = 0;
            while (current != null && lockedIds.add(current) && depth++ <= 100) {
                Map<String, Object> node = nodes.get(current);
                current = node == null ? null : nullableNumber(node.get("parent_node_id"));
            }
        }
        if (lockedIds.isEmpty()) return;
        Map<String, Object> parameters = Map.of("ids", lockedIds);
        jdbc.queryForList("SELECT id FROM node WHERE id IN (:ids) ORDER BY id FOR SHARE", parameters);
        jdbc.queryForList("SELECT id FROM node_alias WHERE node_id IN (:ids) ORDER BY id FOR SHARE", parameters);
        jdbc.queryForList("SELECT id FROM facility WHERE node_id IN (:ids) ORDER BY id FOR SHARE", parameters);
    }

    private static void validateCode(String code, String record, Review review) {
        if (!code.matches("[A-Z][A-Z0-9]{0,19}")) review.error(record, "INVALID_BUILDING_CODE", "buildingCode must be an ASCII code such as T, MH or Z1 (maximum 20 characters).");
    }

    private void validateKey(String key, String record, Set<String> keys, Review review) {
        required(key, 200, record, "sourceRecordKey", review);
        if (key != null && (!key.equals(key.trim()) || !keys.add(key))) review.error(record, "DUPLICATE_SOURCE_RECORD", "Source keys must be unique and have no surrounding whitespace.");
    }

    private void validateText(String introduction, Boolean clear, String hours, String record, Review review) {
        optional(introduction, 500, record, "introduction", review);
        optional(hours, 100, record, "operatingHoursText", review);
        if (Boolean.TRUE.equals(clear) && introduction != null) review.error(record, "CONFLICTING_INTRODUCTION", "clearIntroduction cannot accompany an introduction value.");
        if (introduction != null && (introduction.contains("\n") || introduction.contains("\r"))) review.error(record, "MULTILINE_INTRODUCTION", "introduction must be a single line.");
    }

    private static void required(String value, int max, String record, String field, Review review) {
        if (value == null) review.error(record, "INVALID_FIELD", field + " is required.");
        else optional(value, max, record, field, review);
    }

    private static void optional(String value, int max, String record, String field, Review review) {
        if (value != null && (value.isBlank() || value.length() > max)) review.error(record, "INVALID_FIELD", field + " must be nonblank and at most " + max + " characters.");
    }

    private static Object introduction(String value, Boolean clear, Map<String, Object> existing) {
        return Boolean.TRUE.equals(clear) ? null : preserved(value, existing, "introduction");
    }

    private static Object preserved(String value, Map<String, Object> existing, String column) {
        return value == null ? existing == null ? null : existing.get(column) : value.trim();
    }

    private static Map<String, Object> common(PlaceContentDocument source, String key) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("source_record_key", key);
        values.put("source_url", source.sourceUrl());
        values.put("source_version", source.sourceVersion());
        return values;
    }

    private static void missingIntroduction(Map<String, Object> values, String record, Review review) {
        if (values.get("introduction") == null) review.warnings.add(new Issue(record, "INTRODUCTION_MISSING", "No source-backed introduction is available; null is retained."));
    }

    private void write(Change change) {
        Map<String, Object> parameters = new LinkedHashMap<>(change.values());
        parameters.put("id", change.id());
        parameters.put("imported_at", LocalDateTime.now(ZoneOffset.UTC));
        parameters.put("updated_at", parameters.get("imported_at"));
        if (change.existing() == null) {
            List<String> columns = new ArrayList<>(change.values().keySet());
            columns.add("imported_at");
            columns.add("updated_at");
            jdbc.update("INSERT INTO " + change.table() + " (" + change.keyColumn() + ", " + String.join(", ", columns)
                    + ") VALUES (:id, " + columns.stream().map(c -> ":" + c).collect(java.util.stream.Collectors.joining(", ")) + ")", parameters);
        } else {
            parameters.put("expected_version", change.existing().get("version"));
            String assignments = change.values().keySet().stream().map(c -> c + "=:" + c).collect(java.util.stream.Collectors.joining(", "));
            int changed = jdbc.update("UPDATE " + change.table() + " SET " + assignments
                    + ", imported_at=:imported_at, updated_at=:updated_at, version=version+1 WHERE " + change.keyColumn()
                    + "=:id AND version=:expected_version", parameters);
            if (changed != 1) throw new OptimisticLockingFailureException("Content changed concurrently; review and retry the complete import.");
        }
    }

    private Map<Long, Map<String, Object>> indexed(String sql, String key) {
        Map<Long, Map<String, Object>> result = new LinkedHashMap<>();
        jdbc.queryForList(sql, Map.of()).forEach(row -> result.put(number(row, key), row));
        return result;
    }

    private static String normalizeCode(String value) {
        String normalized = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        return normalized.endsWith("동") ? normalized.substring(0, normalized.length() - 1).strip() : normalized;
    }

    private static String normalizeName(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static String string(Map<String, Object> row, String key) { return row.get(key) == null ? null : row.get(key).toString(); }
    private static long number(Map<String, Object> row, String key) { return ((Number) row.get(key)).longValue(); }
    private static Long nullableNumber(Object value) { return value == null ? null : ((Number) value).longValue(); }
    private static <T> List<T> list(List<T> values) { return values == null ? List.of() : values; }

    private record Change(String table, String keyColumn, Object id, Map<String, Object> existing, Map<String, Object> values) {}

    private static final class Review {
        final List<Issue> errors = new ArrayList<>();
        final List<Issue> warnings = new ArrayList<>();
        final List<Change> changes = new ArrayList<>();
        int unchanged;

        void error(String record, String code, String message) { errors.add(new Issue(record, code, message)); }
        void add(String table, String key, long id, Map<String, Object> old, Map<String, Object> values) { add(new Change(table, key, id, old, values)); }
        void add(Change change) {
            if(changes.stream().anyMatch(c -> c.table().equals(change.table()) && c.id().equals(change.id()))) return;
            if (change.existing() != null && change.values().entrySet().stream().allMatch(e -> Objects.equals(e.getValue(), change.existing().get(e.getKey())))) unchanged++;
            else changes.add(change);
        }
        ImportReport report(boolean applied) {
            int inserts = (int) changes.stream().filter(c -> c.existing() == null).count();
            return new ImportReport(errors.isEmpty(), applied, inserts, changes.size() - inserts, unchanged, List.copyOf(errors), List.copyOf(warnings));
        }
    }
}
