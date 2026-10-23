package com.honggwart.map.domain.place.importer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.honggwart.map.domain.place.application.PlaceAdminService;
import com.honggwart.map.domain.place.application.PlaceCommands.PlaceChange;
import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** One-off migration boundary. Tables are locked only during explicit preview/apply requests. */
@Service
public class PlaceMappingService {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private static final List<String> TABLES = List.of("map_layer", "node", "edge", "node_alias",
            "facility", "building_profile", "facility_profile", "place", "place_node",
            "place_alias", "place_facility_profile", "overlay_image", "map_layer_location", "floor_plan_corners");
    private final JdbcTemplate jdbc;
    private final PlaceAdminService admin;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    public record Report(UUID manifestId, String checksum, String outcome, int places,
                         String beforeFingerprint, String afterFingerprint, Diagnostics diagnostics) {}
    public record Diagnostics(int schemaVersion, String baselineFingerprint, Map<String, Long> counts,
                              Map<Long, Long> layerRevisions, List<Map<String, Object>> roomCandidates,
                              List<Map<String, Object>> crossFloorRoomCandidates,
                              List<Map<String, Object>> unmappedSearchNodes,
                              List<Map<String, Object>> invalidMemberships,
                              List<Map<String, Object>> pendingReview,
                              boolean mappingReadyForActivation) {}

    public PlaceMappingService(JdbcTemplate jdbc, PlaceAdminService admin, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.admin = admin;
        read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        write = new TransactionTemplate(transactions);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        write.setTimeout(120);
    }

    public Diagnostics diagnose() {
        return Objects.requireNonNull(read.execute(status -> diagnostics()));
    }

    public Report preview(PlaceMappingManifest manifest) {
        return execute(manifest, false);
    }

    public Report apply(PlaceMappingManifest manifest) {
        return execute(manifest, true);
    }

    private Report execute(PlaceMappingManifest manifest, boolean apply) {
        validate(manifest);
        String checksum = sha256(JSON.writeValueAsString(manifest));
        return Objects.requireNonNull(write.execute(transaction -> {
            // Freeze the audited source as well as mappings. A concurrent graph writer must finish first.
            // Lock order starts with layers, matching the ordinary editor/admin write boundary.
            jdbc.execute("LOCK TABLE " + String.join(", ", TABLES)
                    + ", place_mapping_run IN SHARE ROW EXCLUSIVE MODE");
            List<String> previous = jdbc.queryForList(
                    "select checksum from place_mapping_run where manifest_id=?", String.class, manifest.manifestId());
            if (!previous.isEmpty()) {
                if (!previous.getFirst().equals(checksum)) conflict("같은 manifestId에 다른 내용이 제출되었습니다.");
                Diagnostics current = diagnostics();
                return new Report(manifest.manifestId(), checksum, "ALREADY_APPLIED", 0,
                        current.baselineFingerprint(), current.baselineFingerprint(), current);
            }
            String before = fingerprint();
            if (!before.equals(manifest.baselineFingerprint())) conflict("진단 이후 데이터가 변경되었습니다. 다시 진단하고 검수하세요.");
            String graphBefore = physicalFingerprint();
            String contentBefore = originalContentFingerprint();
            List<PlaceView> changed = admin.change(manifest.changes(), manifest.layerRevisions());
            if (!graphBefore.equals(physicalFingerprint()) || !contentBefore.equals(originalContentFingerprint())) {
                conflict("장소 전환이 기존 노드·간선·별칭 또는 원본 소개를 변경했습니다.");
            }
            Diagnostics after = diagnostics();
            if (apply) {
                jdbc.update("insert into place_mapping_run(manifest_id,checksum) values(?,?)",
                        manifest.manifestId(), checksum);
            } else {
                // TransactionalEventListener(AFTER_COMMIT) never runs for this transaction.
                transaction.setRollbackOnly();
            }
            return new Report(manifest.manifestId(), checksum, apply ? "APPLIED" : "PREVIEW",
                    changed.size(), before, after.baselineFingerprint(), after);
        }));
    }

    private void validate(PlaceMappingManifest manifest) {
        if (manifest == null || manifest.manifestId() == null || manifest.schemaVersion() != 1
                || manifest.baselineFingerprint() == null || !manifest.baselineFingerprint().matches("[0-9a-f]{64}")
                || manifest.changes() == null || manifest.changes().places() == null
                || manifest.changes().places().isEmpty() || manifest.layerRevisions() == null) {
            invalid("schemaVersion=1, manifestId, 진단 fingerprint, changes, layerRevisions가 필요합니다.");
        }
        for (Map.Entry<Long, Long> revision : manifest.layerRevisions().entrySet()) {
            if (revision.getKey() == null || revision.getKey() <= 0 || revision.getValue() == null || revision.getValue() < 0) {
                invalid("레이어 ID와 revision을 확인하세요.");
            }
        }
        for (PlaceChange change : manifest.changes().places()) {
            if (change == null || change.id() == null || change.members() == null) invalid("장소 및 노드 연결 정보가 필요합니다.");
            if (change.facility() != null) invalid("매핑 manifest에서 소개 콘텐츠를 변경할 수 없습니다. 기존 시설 자료를 이관합니다.");
            for (var member : change.members()) {
                if (member == null || member.nodeId() == null || member.nodeId() <= 0 || member.editorId() != null) {
                    invalid("검수 manifest는 기존 양수 nodeId만 사용합니다.");
                }
            }
            long accesses = change.members().stream().filter(m -> !"BUILDING_ANCHOR".equals(m.role())).count();
            String evidence = manifest.reviewEvidence() == null ? null : manifest.reviewEvidence().get(change.id());
            if (accesses > 1 && (evidence == null || evidence.isBlank())) {
                invalid("복수 문 장소의 검수 근거 reviewEvidence가 필요합니다: " + change.id());
            }
        }
    }

    private Diagnostics diagnostics() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : TABLES) counts.put(table, jdbc.queryForObject("select count(*) from " + table, Long.class));
        Map<Long, Long> revisions = new LinkedHashMap<>();
        jdbc.query("select id,revision from map_layer order by id",
                rs -> { revisions.put(rs.getLong("id"), rs.getLong("revision")); });
        List<Map<String, Object>> candidates = jdbc.queryForList("""
                select n.parent_node_id as building_node_id,n.floor,btrim(n.room_number) as room_number,
                       array_agg(n.id order by n.id) as node_ids,
                       array_agg(distinct n.name order by n.name) as names,
                       array_agg(distinct n.floor_order order by n.floor_order) as floor_orders,
                       array_agg(distinct n.layer_id order by n.layer_id) as layer_ids,
                       array_agg(distinct pn.place_id order by pn.place_id) as place_ids,
                       count(*) as node_count,
                       (count(*)>1 and (count(pn.place_id)<>count(*) or count(distinct pn.place_id)<>1
                         or bool_or(coalesce(p.kind,'') not in ('ROOM','FACILITY')))) as needs_review
                  from node n left join place_node pn on pn.node_id=n.id left join place p on p.id=pn.place_id
                 where n.node_type='POI' and nullif(btrim(n.room_number),'') is not null
                 group by n.parent_node_id,n.floor,btrim(n.room_number)
                 order by n.parent_node_id nulls first,n.floor,btrim(n.room_number)
                """);
        // Informational candidates only: identical numbers on different floors do not prove
        // a shared room. Keep per-floor pendingReview/activation semantics unchanged.
        List<Map<String, Object>> crossFloorCandidates = jdbc.queryForList("""
                select n.parent_node_id as building_node_id,btrim(n.room_number) as room_number,
                       array_agg(n.id order by n.id) as node_ids,
                       array_agg(distinct n.floor order by n.floor) as floors,
                       array_agg(distinct n.floor_order order by n.floor_order) as floor_orders,
                       array_agg(distinct n.layer_id order by n.layer_id) as layer_ids,
                       array_agg(distinct pn.place_id order by pn.place_id) as place_ids,
                       (count(pn.place_id)=count(*) and count(distinct pn.place_id)=1
                         and bool_and(coalesce(p.kind,'')='ROOM')) as mapped_as_one_room
                  from node n left join place_node pn on pn.node_id=n.id left join place p on p.id=pn.place_id
                 where n.node_type='POI' and n.parent_node_id is not null
                   and nullif(btrim(n.room_number),'') is not null
                 group by n.parent_node_id,btrim(n.room_number)
                having count(distinct (n.floor,n.floor_order))>1
                 order by n.parent_node_id,btrim(n.room_number)
                """);
        List<Map<String, Object>> unmapped = jdbc.queryForList("""
                select n.id as node_id,n.name,n.node_type,n.parent_node_id,n.floor,n.floor_order,n.room_number,n.layer_id
                  from node n left join place_node pn on pn.node_id=n.id
                 where n.searchable and n.node_type not in ('WAYPOINT','JUNCTION','VERTICAL_LINK') and pn.node_id is null
                 order by n.id
                """);
        List<Map<String, Object>> invalid = jdbc.queryForList("""
                select p.id as place_id,pn.node_id,p.kind,pn.role,p.legacy_node_id,n.node_type,
                       'INVALID_ROLE_OR_OWNERSHIP' as reason
                  from place_node pn join place p on p.id=pn.place_id left join node n on n.id=pn.node_id
                  left join place b on b.id=p.building_place_id
                 where n.id is null
                    or (p.kind='BUILDING' and pn.role not in ('BUILDING_ANCHOR','BUILDING_ENTRANCE'))
                    or (p.kind='ROOM' and pn.role<>'ROOM_DOOR')
                    or (p.kind='FACILITY' and pn.role<>'FACILITY_ACCESS')
                    or (p.kind='POI' and pn.role<>'POI_ACCESS')
                    or (pn.role='BUILDING_ANCHOR' and n.node_type<>'SYMBOLIC')
                    or (pn.role='BUILDING_ENTRANCE' and (n.node_type<>'ENTRANCE' or n.parent_node_id is distinct from p.legacy_node_id))
                    or (pn.role not in ('BUILDING_ANCHOR','BUILDING_ENTRANCE') and n.node_type<>'POI')
                    or (p.kind in ('FACILITY','POI') and p.building_place_id is not null
                        and n.parent_node_id is distinct from b.legacy_node_id)
                    or (p.kind in ('FACILITY','POI') and p.floor is not null
                        and (n.floor is distinct from p.floor or n.floor_order is distinct from p.floor_order))
                    or (p.kind='ROOM' and (b.kind is distinct from 'BUILDING'
                        or n.parent_node_id is distinct from b.legacy_node_id
                        or btrim(n.room_number) is distinct from p.room_number
                        or (pn.node_id=p.legacy_node_id
                            and (n.floor is distinct from p.floor or n.floor_order is distinct from p.floor_order))
                        or exists (select 1 from place_node other join node door on door.id=other.node_id
                            where other.place_id=p.id and door.floor=n.floor and door.floor_order<>n.floor_order)))
                 order by p.id,pn.node_id
                """);
        // JDBC Array objects cannot be sent directly as portable JSON.
        candidates = candidates.stream().map(PlaceMappingService::jsonValues).toList();
        crossFloorCandidates = crossFloorCandidates.stream().map(PlaceMappingService::jsonValues).toList();
        List<Map<String, Object>> pending = candidates.stream().filter(row -> Boolean.TRUE.equals(row.get("needs_review"))).toList();
        return new Diagnostics(1, fingerprint(), Map.copyOf(counts), Map.copyOf(revisions), candidates,
                crossFloorCandidates, unmapped, invalid, pending, unmapped.isEmpty() && invalid.isEmpty() && pending.isEmpty());
    }

    private static Map<String, Object> jsonValues(Map<String, Object> row) {
        Map<String, Object> values = new LinkedHashMap<>(row);
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (entry.getValue() instanceof java.sql.Array array) {
                try {
                    entry.setValue(java.util.Arrays.asList((Object[]) array.getArray()));
                    array.free();
                } catch (java.sql.SQLException exception) {
                    throw new IllegalStateException("Cannot read diagnostic values", exception);
                }
            }
        }
        return values;
    }

    private String fingerprint() {
        return digestTables(TABLES, false);
    }

    private String physicalFingerprint() {
        return digestTables(List.of("node", "edge", "node_alias", "overlay_image", "map_layer_location", "floor_plan_corners"), false);
    }

    private String originalContentFingerprint() {
        return digestTables(List.of("building_profile", "facility", "facility_profile"), true);
    }

    private String digestTables(List<String> tables, boolean originalContentOnly) {
        MessageDigest digest = digest();
        for (String table : tables) {
            digest.update((table + "\n").getBytes(StandardCharsets.UTF_8));
            String projection = "to_jsonb(t)";
            if ("overlay_image".equals(table)) projection += " - 'content'";
            if (originalContentOnly && "building_profile".equals(table)) {
                projection += " - 'place_id' - 'version' - 'updated_at' - 'facility_inventory_complete'";
            } else if (originalContentOnly && "facility".equals(table)) {
                projection += " - 'place_id'";
            }
            // Identifiers are private constants. JSONB supplies a stable representation, including NULL.
            jdbc.query("select (" + projection + ")::text as row from " + table + " t order by (" + projection + ")::text",
                    rs -> { digest.update(rs.getString("row").getBytes(StandardCharsets.UTF_8)); digest.update((byte) '\n'); });
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String sha256(String input) {
        return HexFormat.of().formatHex(digest().digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void invalid(String message) {
        throw new CustomException(ErrorCode.INVALID_PARAMETER, message);
    }

    private static void conflict(String message) {
        throw new CustomException(ErrorCode.PLACE_CONFLICT, message);
    }
}
