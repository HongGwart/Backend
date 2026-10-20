-- Expand only: real buildings/rooms are bound by a reviewed manifest, never by name.
CREATE TABLE place (
    id UUID PRIMARY KEY,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('BUILDING','ROOM','FACILITY','POI')),
    display_name VARCHAR(200) NOT NULL CHECK (btrim(display_name) <> ''),
    building_place_id UUID REFERENCES place(id) DEFERRABLE INITIALLY DEFERRED,
    floor VARCHAR(20), floor_order INTEGER, room_number VARCHAR(20),
    searchable BOOLEAN NOT NULL DEFAULT false,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ARCHIVED')),
    legacy_node_id BIGINT,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT now(), updated_at TIMESTAMP NOT NULL DEFAULT now(),
    CHECK (status <> 'ACTIVE' OR legacy_node_id IS NOT NULL),
    CHECK (kind <> 'BUILDING' OR building_place_id IS NULL),
    CHECK (kind <> 'ROOM' OR (building_place_id IS NOT NULL AND floor IS NOT NULL AND floor_order IS NOT NULL AND nullif(btrim(room_number),'') IS NOT NULL))
);
CREATE INDEX idx_place_building ON place(building_place_id);
CREATE TABLE place_node (
    node_id BIGINT PRIMARY KEY REFERENCES node(id) ON DELETE CASCADE,
    place_id UUID NOT NULL REFERENCES place(id),
    role VARCHAR(32) NOT NULL CHECK (role IN ('BUILDING_ANCHOR','BUILDING_ENTRANCE','ROOM_DOOR','FACILITY_ACCESS','POI_ACCESS')),
    is_primary BOOLEAN NOT NULL DEFAULT false,
    UNIQUE(place_id,node_id)
);
CREATE INDEX idx_place_node_place ON place_node(place_id);
CREATE UNIQUE INDEX uq_place_primary ON place_node(place_id) WHERE is_primary;
CREATE UNIQUE INDEX uq_place_anchor ON place_node(place_id) WHERE role='BUILDING_ANCHOR';
ALTER TABLE place ADD CONSTRAINT fk_place_representative FOREIGN KEY(id,legacy_node_id)
    REFERENCES place_node(place_id,node_id) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE place_alias (
    place_id UUID NOT NULL REFERENCES place(id), alias VARCHAR(200) NOT NULL CHECK(btrim(alias)<>''),
    PRIMARY KEY(place_id,alias)
);
CREATE TABLE place_facility_profile (
    place_id UUID PRIMARY KEY REFERENCES place(id),
    category VARCHAR(32) NOT NULL, on_campus BOOLEAN NOT NULL DEFAULT true,
    introduction VARCHAR(500), operating_hours_text VARCHAR(100),
    source_record_key VARCHAR(200), source_url TEXT, source_version VARCHAR(100), imported_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT now(), updated_at TIMESTAMP NOT NULL DEFAULT now(), version BIGINT NOT NULL DEFAULT 0,
    CHECK(introduction IS NULL OR btrim(introduction)<>'')
);
ALTER TABLE building_profile ADD COLUMN place_id UUID UNIQUE REFERENCES place(id);
ALTER TABLE building_profile DROP CONSTRAINT building_profile_building_node_id_fkey;
ALTER TABLE building_profile ADD CONSTRAINT building_profile_building_node_id_fkey
    FOREIGN KEY(building_node_id) REFERENCES node(id) ON DELETE RESTRICT;
ALTER TABLE facility ADD COLUMN place_id UUID REFERENCES place(id);
CREATE INDEX idx_facility_place ON facility(place_id);
CREATE TABLE place_change_audit (
    id BIGSERIAL PRIMARY KEY, place_id UUID NOT NULL, previous_legacy_node_id BIGINT,
    operation VARCHAR(40) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE TABLE place_mapping_run (
    manifest_id UUID PRIMARY KEY, checksum VARCHAR(64) NOT NULL, applied_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE TABLE search_index_failure (
    place_id UUID PRIMARY KEY, attempts INTEGER NOT NULL DEFAULT 1,
    last_error TEXT NOT NULL, updated_at TIMESTAMP NOT NULL DEFAULT now()
);

-- Deferred validation allows atomic membership reassignment, but also protects direct SQL.
CREATE FUNCTION validate_logical_places() RETURNS trigger AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM place p LEFT JOIN place b ON b.id=p.building_place_id
        WHERE p.building_place_id IS NOT NULL AND (b.kind<>'BUILDING' OR b.id=p.id)
    ) THEN RAISE EXCEPTION 'place building must be a distinct BUILDING' USING ERRCODE='23514'; END IF;
    IF EXISTS (
        SELECT 1 FROM place_node pn JOIN place p ON p.id=pn.place_id JOIN node n ON n.id=pn.node_id
        LEFT JOIN place b ON b.id=p.building_place_id
        WHERE (p.kind='BUILDING' AND pn.role NOT IN ('BUILDING_ANCHOR','BUILDING_ENTRANCE'))
           OR (p.kind='ROOM' AND pn.role<>'ROOM_DOOR')
           OR (p.kind='FACILITY' AND pn.role<>'FACILITY_ACCESS')
           OR (p.kind='POI' AND pn.role<>'POI_ACCESS')
           OR (pn.role='BUILDING_ANCHOR' AND n.node_type<>'SYMBOLIC')
           OR (pn.role='BUILDING_ENTRANCE' AND (n.node_type<>'ENTRANCE' OR n.parent_node_id IS DISTINCT FROM p.legacy_node_id))
           OR (pn.role NOT IN ('BUILDING_ANCHOR','BUILDING_ENTRANCE') AND n.node_type<>'POI')
           OR (p.kind IN ('FACILITY','POI') AND p.building_place_id IS NOT NULL AND n.parent_node_id IS DISTINCT FROM b.legacy_node_id)
           OR (p.kind IN ('FACILITY','POI') AND p.floor IS NOT NULL AND (n.floor IS DISTINCT FROM p.floor OR n.floor_order IS DISTINCT FROM p.floor_order))
           OR (p.kind='ROOM' AND (n.parent_node_id IS DISTINCT FROM b.legacy_node_id OR n.floor IS DISTINCT FROM p.floor
                OR n.floor_order IS DISTINCT FROM p.floor_order OR btrim(n.room_number) IS DISTINCT FROM p.room_number))
    ) THEN RAISE EXCEPTION 'place member role or building/floor/room mismatch' USING ERRCODE='23514'; END IF;
    IF EXISTS (
        SELECT 1 FROM place p WHERE p.status='ACTIVE' AND NOT EXISTS (
            SELECT 1 FROM place_node pn WHERE pn.place_id=p.id AND pn.node_id=p.legacy_node_id AND (p.kind='BUILDING' OR pn.is_primary))
    ) THEN RAISE EXCEPTION 'active place must have a primary representative member' USING ERRCODE='23514'; END IF;
    IF EXISTS (SELECT 1 FROM place_facility_profile f JOIN place p ON p.id=f.place_id WHERE p.kind<>'FACILITY')
        THEN RAISE EXCEPTION 'facility profile requires FACILITY place' USING ERRCODE='23514'; END IF;
    IF EXISTS (SELECT 1 FROM building_profile bp JOIN place p ON p.id=bp.place_id
               WHERE p.kind<>'BUILDING' OR p.legacy_node_id IS DISTINCT FROM bp.building_node_id)
        THEN RAISE EXCEPTION 'building profile must match place anchor' USING ERRCODE='23514'; END IF;
    IF EXISTS (SELECT 1 FROM facility f JOIN place_node pn ON pn.node_id=f.node_id JOIN place p ON p.id=pn.place_id
               WHERE p.kind<>'FACILITY' OR f.place_id IS DISTINCT FROM p.id)
        THEN RAISE EXCEPTION 'legacy facility must match canonical membership' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$ LANGUAGE plpgsql;
CREATE CONSTRAINT TRIGGER validate_place_rows AFTER INSERT OR UPDATE OR DELETE ON place
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();
CREATE CONSTRAINT TRIGGER validate_place_members AFTER INSERT OR UPDATE OR DELETE ON place_node
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();
CREATE CONSTRAINT TRIGGER validate_place_physical_nodes AFTER UPDATE OF parent_node_id,node_type,floor,floor_order,room_number OR DELETE ON node
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();
CREATE CONSTRAINT TRIGGER validate_place_facility AFTER INSERT OR UPDATE ON place_facility_profile
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();

CREATE CONSTRAINT TRIGGER validate_place_building_profile AFTER INSERT OR UPDATE ON building_profile
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();
CREATE CONSTRAINT TRIGGER validate_place_legacy_facility AFTER INSERT OR UPDATE ON facility
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION validate_logical_places();

CREATE FUNCTION invalidate_logical_place_inventory() RETURNS trigger AS $$
BEGIN
    IF TG_OP='UPDATE' AND TG_TABLE_NAME='place_facility_profile' THEN
        IF OLD.category IS NOT DISTINCT FROM NEW.category AND OLD.on_campus IS NOT DISTINCT FROM NEW.on_campus THEN RETURN NULL; END IF;
    ELSIF TG_OP='UPDATE' AND TG_TABLE_NAME='place' THEN
        IF OLD.building_place_id IS NOT DISTINCT FROM NEW.building_place_id AND OLD.kind IS NOT DISTINCT FROM NEW.kind
           AND OLD.status IS NOT DISTINCT FROM NEW.status THEN RETURN NULL; END IF;
    END IF;
    UPDATE building_profile SET facility_inventory_complete=false,version=version+1,updated_at=now()
    WHERE facility_inventory_complete=true;
    RETURN NULL;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER invalidate_inventory_after_place_change AFTER INSERT OR UPDATE OR DELETE ON place
    FOR EACH ROW EXECUTE FUNCTION invalidate_logical_place_inventory();
CREATE TRIGGER invalidate_inventory_after_membership_change AFTER INSERT OR UPDATE OR DELETE ON place_node
    FOR EACH STATEMENT EXECUTE FUNCTION invalidate_logical_place_inventory();
CREATE TRIGGER invalidate_inventory_after_place_facility_change AFTER INSERT OR UPDATE OR DELETE ON place_facility_profile
    FOR EACH ROW EXECUTE FUNCTION invalidate_logical_place_inventory();
