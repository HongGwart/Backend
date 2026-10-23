-- A room is a logical destination; its doors may be on different physical floors.
-- Preserve every existing UUID, membership, representative and graph node/edge.
-- The legacy floor columns remain the representative door's floor for compatibility.
COMMENT ON COLUMN place.floor IS
    'ROOM: representative door floor, not a restriction on other doors; actual access floors come from place_node JOIN node';
COMMENT ON COLUMN place.floor_order IS
    'ROOM: representative door floor order; each physical door retains node.floor_order';
COMMENT ON TABLE place_node IS
    'Explicit reviewed place membership. ROOM doors share building and room number, but may span floors. No implicit routing edges.';

CREATE OR REPLACE FUNCTION validate_logical_places() RETURNS trigger AS $$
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
           OR (p.kind='ROOM' AND (
                n.parent_node_id IS DISTINCT FROM b.legacy_node_id
                OR btrim(n.room_number) IS DISTINCT FROM p.room_number
                OR (pn.node_id=p.legacy_node_id AND
                    (n.floor IS DISTINCT FROM p.floor OR n.floor_order IS DISTINCT FROM p.floor_order))))
    ) THEN RAISE EXCEPTION 'place member role or building/representative floor/room mismatch' USING ERRCODE='23514'; END IF;
    -- Multiple floors are allowed; contradictory ordering for the same floor is not.
    IF EXISTS (
        SELECT 1 FROM place_node pn JOIN place p ON p.id=pn.place_id JOIN node n ON n.id=pn.node_id
        WHERE p.kind='ROOM' GROUP BY p.id,n.floor HAVING min(n.floor_order)<>max(n.floor_order)
    ) THEN RAISE EXCEPTION 'room doors on the same floor must agree on floor_order' USING ERRCODE='23514'; END IF;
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
