-- Content belongs to a verified building/facility identity, independently of
-- graph snapshots and the existing full-replacement node/facility APIs.
LOCK TABLE facility IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
  duplicate_node_ids TEXT;
BEGIN
  SELECT string_agg(node_id::text, ', ' ORDER BY node_id)
    INTO duplicate_node_ids
    FROM (SELECT node_id FROM facility GROUP BY node_id HAVING count(*) > 1) duplicates;
  IF duplicate_node_ids IS NOT NULL THEN
    RAISE EXCEPTION 'Cannot create place profiles: multiple facility rows reference node_id(s): %', duplicate_node_ids
      USING ERRCODE = '23505',
            HINT = 'Review the duplicate facilities and their source data before retrying. This migration does not merge or delete them.';
  END IF;
END $$;

ALTER TABLE facility ADD CONSTRAINT uq_facility_node UNIQUE (node_id);

CREATE TABLE building_profile (
  building_node_id             BIGINT PRIMARY KEY REFERENCES node(id) ON DELETE CASCADE,
  building_code                VARCHAR(20) NOT NULL UNIQUE,
  building_name                VARCHAR(200) NOT NULL,
  introduction                 VARCHAR(500),
  main_entrance_text           TEXT,
  operating_hours_text         VARCHAR(100),
  facility_inventory_complete BOOLEAN NOT NULL DEFAULT false,
  source_record_key            VARCHAR(200) NOT NULL,
  source_url                   TEXT NOT NULL,
  source_version               VARCHAR(100) NOT NULL,
  imported_at                  TIMESTAMP NOT NULL,
  created_at                   TIMESTAMP NOT NULL DEFAULT now(),
  updated_at                   TIMESTAMP NOT NULL DEFAULT now(),
  version                      BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT ck_building_profile_introduction CHECK (introduction IS NULL OR btrim(introduction) <> '')
);

CREATE TABLE facility_profile (
  facility_id          BIGINT PRIMARY KEY REFERENCES facility(id) ON DELETE CASCADE,
  introduction         VARCHAR(500),
  operating_hours_text VARCHAR(100),
  source_record_key    VARCHAR(200) NOT NULL,
  source_url           TEXT NOT NULL,
  source_version       VARCHAR(100) NOT NULL,
  imported_at          TIMESTAMP NOT NULL,
  created_at           TIMESTAMP NOT NULL DEFAULT now(),
  updated_at           TIMESTAMP NOT NULL DEFAULT now(),
  version              BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT ck_facility_profile_introduction CHECK (introduction IS NULL OR btrim(introduction) <> '')
);

-- One source facility may have several explicitly mapped entrance nodes.
CREATE INDEX idx_facility_profile_source_record ON facility_profile(source_record_key);

-- A review certifies an inventory, not all future graph states. Invalidate the
-- small campus-wide catalogue conservatively when membership can change. This
-- also covers direct SQL, FK cascades and editor transfers without depending on
-- any one application write path. A subsequent reviewed import can certify it.
CREATE FUNCTION invalidate_place_inventory_review() RETURNS trigger AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF TG_TABLE_NAME = 'node' THEN
      IF OLD.parent_node_id IS NOT DISTINCT FROM NEW.parent_node_id THEN RETURN NEW; END IF;
    ELSE
      IF OLD.node_id IS NOT DISTINCT FROM NEW.node_id
         AND OLD.category IS NOT DISTINCT FROM NEW.category
         AND OLD.on_campus IS NOT DISTINCT FROM NEW.on_campus THEN RETURN NEW; END IF;
    END IF;
  END IF;
  UPDATE building_profile
     SET facility_inventory_complete=false, version=version+1, updated_at=now()
   WHERE facility_inventory_complete=true;
  RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER invalidate_inventory_after_node_change
  AFTER DELETE OR UPDATE OF parent_node_id ON node
  FOR EACH ROW EXECUTE FUNCTION invalidate_place_inventory_review();

CREATE TRIGGER invalidate_inventory_after_facility_change
  AFTER INSERT OR DELETE OR UPDATE OF node_id, category, on_campus ON facility
  FOR EACH ROW EXECUTE FUNCTION invalidate_place_inventory_review();
