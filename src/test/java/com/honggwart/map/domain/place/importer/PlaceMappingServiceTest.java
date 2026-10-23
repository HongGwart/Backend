package com.honggwart.map.domain.place.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.honggwart.map.domain.place.application.PlaceAdminService;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.ChangeSet;
import com.honggwart.map.domain.place.application.PlaceCommands.MemberInput;
import com.honggwart.map.domain.place.application.PlaceCommands.PlaceChange;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/** Applies production command logic only to disposable PostgreSQL, without booting ES or the app. */
@Testcontainers
class PlaceMappingServiceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    static DataSource dataSource;
    final UUID building = new UUID(0, 100), room = new UUID(0, 101);
    JdbcTemplate jdbc;
    PlaceMappingService service;
    AtomicInteger committedEvents;

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).placeholders(Map.of("remove_seed_data", "true")).load().migrate();
    }

    @BeforeEach
    void fixtures() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("TRUNCATE node,place,place_mapping_run,place_change_audit CASCADE");
        jdbc.execute("""
                insert into node(id,name,node_type,floor,floor_order,lat,lng,searchable,parent_node_id,room_number) values
                (100,'T동','SYMBOLIC','0',0,0,0,true,null,null),
                (101,'T501 앞문','POI','5',5,37.55,126.92,true,100,'501'),
                (102,'T501 뒷문','POI','5',5,37.551,126.92,true,100,'501')
                """);
        jdbc.execute("insert into map_layer(id,name,building_node_id,floor,floor_order,revision) values(10,'T5',100,'5',5,0)");
        jdbc.execute("update node set layer_id=10 where id in (101,102)");
        jdbc.execute("insert into node_alias(node_id,alias) values(100,'공학관')");
        jdbc.execute("insert into edge(from_node_id,to_node_id,weight,edge_type,is_indoor) values(101,102,10,'CORRIDOR',true)");
        jdbc.execute("""
                insert into building_profile(building_node_id,building_code,building_name,introduction,source_record_key,source_url,source_version,imported_at)
                values(100,'T','공학관','원문 소개','building:T','https://example.org/source','v1',now())
                """);
        committedEvents = new AtomicInteger();
        ApplicationEventPublisher publisher = event -> TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override public void afterCommit() { committedEvents.incrementAndGet(); }
                });
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(jdbc);
        PlaceCommands commands = new PlaceCommands(named, new PlaceCatalog(named), publisher, false);
        service = new PlaceMappingService(jdbc, new PlaceAdminService(commands, named), new DataSourceTransactionManager(dataSource));
    }

    @Test
    void diagnosesCandidatesWithoutAutomaticallyMappingThem() {
        var report = service.diagnose();
        assertThat(report.baselineFingerprint()).matches("[0-9a-f]{64}");
        assertThat(report.unmappedSearchNodes()).hasSize(3);
        assertThat(report.roomCandidates()).hasSize(1);
        assertThat(report.pendingReview()).hasSize(1);
        assertThat(report.roomCandidates().getFirst().get("node_ids")).isEqualTo(List.of(101L, 102L));
        assertThat(report.layerRevisions()).containsEntry(10L, 0L);
        assertThat(report.mappingReadyForActivation()).isFalse();
        assertThat(count("place")).isZero();
    }

    @Test
    void previewRollsBackRowsRevisionsAndCommitEventsThenApplyIsIdempotent() {
        PlaceMappingManifest manifest = manifest();
        List<Map<String, Object>> nodes = jdbc.queryForList("select * from node order by id");
        List<Map<String, Object>> edges = jdbc.queryForList("select * from edge order by id");
        var preview = service.preview(manifest);
        assertThat(preview.outcome()).isEqualTo("PREVIEW");
        assertThat(preview.places()).isEqualTo(2);
        assertThat(preview.diagnostics().mappingReadyForActivation()).isTrue();
        assertThat(count("place")).isZero();
        assertThat(count("place_mapping_run")).isZero();
        assertThat(jdbc.queryForObject("select revision from map_layer where id=10", Long.class)).isZero();
        assertThat(service.diagnose().baselineFingerprint()).isEqualTo(manifest.baselineFingerprint());
        assertThat(committedEvents.get()).isZero();

        var applied = service.apply(manifest);
        assertThat(applied.outcome()).isEqualTo("APPLIED");
        assertThat(count("place")).isEqualTo(2);
        assertThat(count("place_mapping_run")).isEqualTo(1);
        assertThat(committedEvents.get()).isPositive();
        int events = committedEvents.get();
        String after = service.diagnose().baselineFingerprint();
        assertThat(jdbc.queryForList("select * from node order by id")).isEqualTo(nodes);
        assertThat(jdbc.queryForList("select * from edge order by id")).isEqualTo(edges);
        assertThat(jdbc.queryForObject("select introduction from building_profile where building_node_id=100", String.class))
                .isEqualTo("원문 소개");
        assertThat(jdbc.queryForObject("select place_id from building_profile where building_node_id=100", UUID.class))
                .isEqualTo(building);

        assertThat(service.apply(manifest).outcome()).isEqualTo("ALREADY_APPLIED");
        assertThat(service.diagnose().baselineFingerprint()).isEqualTo(after);
        assertThat(committedEvents.get()).isEqualTo(events);
    }

    @Test
    void changedPayloadCannotReuseAnAppliedManifestId() {
        PlaceMappingManifest manifest = manifest();
        service.apply(manifest);
        PlaceMappingManifest altered = new PlaceMappingManifest(manifest.manifestId(), 1, manifest.baselineFingerprint(),
                manifest.changes(), manifest.layerRevisions(), Map.of(room, "다른 검수 기록"));
        assertConflict(() -> service.apply(altered));
        assertThat(count("place_mapping_run")).isEqualTo(1);
    }

    @Test
    void changesAfterDiagnosisRejectTheEntireManifest() {
        PlaceMappingManifest manifest = manifest();
        jdbc.execute("update node set lat=38 where id=102");
        assertConflict(() -> service.apply(manifest));
        assertThat(count("place")).isZero();
        assertThat(count("place_mapping_run")).isZero();
        assertThat(committedEvents.get()).isZero();
    }

    @Test
    void wrongLayerRevisionRollsBackWithoutPublishing() {
        PlaceMappingManifest source = manifest();
        PlaceMappingManifest manifest = new PlaceMappingManifest(source.manifestId(), 1, source.baselineFingerprint(),
                source.changes(), Map.of(10L, 99L), source.reviewEvidence());
        assertThatThrownBy(() -> service.apply(manifest)).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT);
        assertThat(count("place")).isZero();
        assertThat(committedEvents.get()).isZero();
    }

    @Test
    void invalidRoomMembershipRollsBackEarlierBuildingWrites() {
        PlaceMappingManifest source = manifest();
        List<PlaceChange> changes = new ArrayList<>(source.changes().places());
        PlaceChange old = changes.get(1);
        changes.set(1, new PlaceChange(old.id(), null, "ROOM", old.displayName(), building, "6", 6, "501",
                true, "ACTIVE", old.members(), List.of(), null));
        PlaceMappingManifest invalid = new PlaceMappingManifest(source.manifestId(), 1, source.baselineFingerprint(),
                new ChangeSet(changes), source.layerRevisions(), source.reviewEvidence());
        assertConflict(() -> service.apply(invalid));
        assertThat(count("place")).isZero();
        assertThat(jdbc.queryForObject("select place_id from building_profile where building_node_id=100", UUID.class)).isNull();
        assertThat(committedEvents.get()).isZero();
    }

    @Test
    void multiDoorGroupingRequiresAnExplicitReviewRecord() {
        PlaceMappingManifest source = manifest();
        PlaceMappingManifest unreviewed = new PlaceMappingManifest(source.manifestId(), 1, source.baselineFingerprint(),
                source.changes(), source.layerRevisions(), Map.of());
        assertThatThrownBy(() -> service.preview(unreviewed)).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        assertThat(count("place")).isZero();
    }

    @Test
    void crossFloorCandidatesRequireReviewAndAllLayerRevisionsButPreserveThePhysicalGraph() {
        jdbc.execute("insert into map_layer(id,name,building_node_id,floor,floor_order,revision) values(11,'TB1',100,'B1',-1,0)");
        jdbc.execute("update node set floor='B1',floor_order=-1,layer_id=11 where id=102");
        var before=service.diagnose();
        assertThat(before.crossFloorRoomCandidates()).singleElement().satisfies(candidate -> {
            assertThat(candidate.get("node_ids")).isEqualTo(List.of(101L,102L));
            assertThat(candidate.get("mapped_as_one_room")).isEqualTo(false);
        });
        assertThat(before.roomCandidates()).hasSize(2);
        assertThat(before.pendingReview()).isEmpty();
        PlaceMappingManifest source=manifest();
        assertThatThrownBy(()->service.preview(source)).isInstanceOf(CustomException.class)
                .extracting(e->((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.LAYER_CONFLICT);
        PlaceMappingManifest reviewed=new PlaceMappingManifest(source.manifestId(),1,source.baselineFingerprint(),
                source.changes(),Map.of(10L,0L,11L,0L),Map.of(room,"두 층 도면에서 동일 복층 호실의 문으로 검수한 테스트 fixture"));
        List<Map<String,Object>> physical=jdbc.queryForList("select * from node order by id");
        var preview=service.preview(reviewed);
        assertThat(preview.diagnostics().invalidMemberships()).isEmpty();
        assertThat(preview.diagnostics().crossFloorRoomCandidates()).singleElement()
                .satisfies(candidate->assertThat(candidate.get("mapped_as_one_room")).isEqualTo(true));
        assertThat(count("place")).isZero();
        var applied=service.apply(reviewed);
        assertThat(applied.diagnostics().mappingReadyForActivation()).isTrue();
        assertThat(jdbc.queryForList("select * from node order by id")).isEqualTo(physical);
        assertThat(jdbc.queryForList("select revision from map_layer order by id",Long.class)).containsExactly(1L,1L);
    }

    private PlaceMappingManifest manifest() {
        PlaceChange anchor = new PlaceChange(building, null, "BUILDING", "T동", null, null, null, null, true, "ACTIVE",
                List.of(new MemberInput(100L, null, "BUILDING_ANCHOR", true)), List.of("공학관"), null);
        PlaceChange classroom = new PlaceChange(room, null, "ROOM", "T501", building, "5", 5, "501", true, "ACTIVE",
                List.of(new MemberInput(101L, null, "ROOM_DOOR", true),
                        new MemberInput(102L, null, "ROOM_DOOR", false)), List.of(), null);
        return new PlaceMappingManifest(UUID.randomUUID(), 1, service.diagnose().baselineFingerprint(),
                new ChangeSet(List.of(anchor, classroom)), Map.of(10L, 0L),
                Map.of(room, "검수한 T동 5층 도면에서 501호의 앞문과 뒷문임을 확인"));
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private static void assertConflict(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.PLACE_CONFLICT);
    }
}
