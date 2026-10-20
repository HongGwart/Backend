package com.honggwart.map.domain.place;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Upgrade real V9 data and exercise deferred invariants through SQL, bypassing application validation. */
@Testcontainers
class MultiFloorRoomMigrationTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    private static final UUID BUILDING = new UUID(0,100), ROOM = new UUID(0,101);
    private String schema;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;

    @BeforeEach
    void v9Fixture() {
        schema="multifloor_"+UUID.randomUUID().toString().replace("-","");
        flyway("9").migrate();
        String url=POSTGRES.getJdbcUrl();
        var dataSource=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,
                POSTGRES.getUsername(),POSTGRES.getPassword());
        jdbc=new JdbcTemplate(dataSource);
        transaction=new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.execute("""
                insert into node(id,name,node_type,parent_node_id,floor,floor_order,room_number,lat,lng) values
                (100,'T동','SYMBOLIC',null,'0',0,null,0,0),
                (200,'다른 건물','SYMBOLIC',null,'0',0,null,0,0),
                (101,'011호 대표 문','POI',100,'1',1,'011',37.55,126.92),
                (102,'011호 옆문','POI',100,'1',1,'011',37.551,126.92),
                (103,'011호 지하 문','POI',100,'B1',-1,'011',37.552,126.92)
                """);
        transaction.executeWithoutResult(status -> {
            jdbc.update("insert into place(id,kind,display_name,legacy_node_id) values(?,'BUILDING','T동',100)",BUILDING);
            jdbc.update("insert into place_node values(100,?,'BUILDING_ANCHOR',true)",BUILDING);
            jdbc.update("""
                    insert into place(id,kind,display_name,building_place_id,floor,floor_order,room_number,legacy_node_id)
                    values(?,'ROOM','T동 011호',?,'1',1,'011',101)
                    """,ROOM,BUILDING);
            jdbc.update("insert into place_node values(101,?,'ROOM_DOOR',true),(102,?,'ROOM_DOOR',false)",ROOM,ROOM);
        });
    }

    @Test
    void upgradePreservesV9DataAndOnlyThenAllowsCrossFloorMembership() {
        assertThatThrownBy(this::addBasementDoor).isInstanceOf(DataIntegrityViolationException.class);
        var before=snapshot();
        assertThat(flyway("10").migrate().migrationsExecuted).isEqualTo(1);
        assertThat(snapshot()).isEqualTo(before);
        addBasementDoor();
        assertThat(jdbc.queryForList("select node_id from place_node where place_id=? order by node_id",Long.class,ROOM))
                .containsExactly(101L,102L,103L);
        assertThat(jdbc.queryForMap("select floor,floor_order,legacy_node_id from place where id=?",ROOM))
                .containsEntry("floor","1").containsEntry("floor_order",1).containsEntry("legacy_node_id",101L);
        assertThat(flyway("10").migrate().migrationsExecuted).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings={
            "update node set parent_node_id=200 where id=103",
            "update node set room_number='012' where id=103",
            "update node set node_type='ENTRANCE' where id=103",
            "update node set floor_order=2 where id=102",
            "update node set floor='B1' where id=102",
            "update node set floor='B1',floor_order=-1 where id=101",
            "update place set floor='B1' where kind='ROOM'",
            "update place set floor_order=-1 where kind='ROOM'",
            "update place_node set is_primary=false where node_id=101",
            "delete from node where id=101"
    })
    void directSqlStillRejectsInvalidOwnershipRoleAndRepresentative(String sql) {
        flyway("10").migrate();
        addBasementDoor();
        var before=snapshot();
        assertThatThrownBy(()->jdbc.execute(sql)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void primaryCanMoveToAnotherFloorOnlyWithItsRepresentativeMetadataInTheSameTransaction() {
        flyway("10").migrate();
        addBasementDoor();
        transaction.executeWithoutResult(status -> {
            jdbc.update("update place_node set is_primary=false where node_id=101");
            jdbc.update("update place_node set is_primary=true where node_id=103");
            jdbc.update("update place set legacy_node_id=103,floor='B1',floor_order=-1 where id=?",ROOM);
        });
        assertThat(jdbc.queryForMap("select legacy_node_id,floor,floor_order from place where id=?",ROOM))
                .containsEntry("legacy_node_id",103L).containsEntry("floor","B1").containsEntry("floor_order",-1);
        assertThat(jdbc.queryForObject("select floor from node where id=101",String.class)).isEqualTo("1");
    }

    private void addBasementDoor() {
        jdbc.update("insert into place_node values(103,?,'ROOM_DOOR',false)",ROOM);
    }
    private List<List<Map<String,Object>>> snapshot() {
        return List.of("node","edge","place","place_node","place_alias").stream()
                .map(table->jdbc.queryForList("select to_jsonb(t)::text as row from "+table+" t order by to_jsonb(t)::text"))
                .toList();
    }
    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword())
                .schemas(schema).defaultSchema(schema).placeholders(Map.of("remove_seed_data","true")).target(target).load();
    }
}
