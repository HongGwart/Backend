-- Shared geojson.io editing workspace.
-- `floor` is a stable display/code value ("B1", "L", "10") while floor_order is
-- the sortable routing value.
ALTER TABLE node RENAME COLUMN floor TO floor_order;
ALTER TABLE node ADD COLUMN floor VARCHAR(20);
UPDATE node SET floor = floor_order::text;
ALTER TABLE node ALTER COLUMN floor SET NOT NULL;
ALTER TABLE node ALTER COLUMN floor SET DEFAULT '0';

CREATE TABLE map_layer (
  id               BIGSERIAL PRIMARY KEY,
  name             VARCHAR(120) NOT NULL,
  building_node_id BIGINT NOT NULL REFERENCES node(id),
  floor            VARCHAR(20) NOT NULL,
  floor_order      INTEGER NOT NULL,
  revision         BIGINT NOT NULL DEFAULT 0,
  created_at       TIMESTAMP NOT NULL DEFAULT now(),
  updated_at       TIMESTAMP NOT NULL DEFAULT now(),
  CONSTRAINT uq_map_layer_building_floor UNIQUE(building_node_id, floor)
);
CREATE UNIQUE INDEX uq_map_layer_name_ci ON map_layer(lower(name));

ALTER TABLE node ADD COLUMN layer_id BIGINT NULL REFERENCES map_layer(id) ON DELETE CASCADE;
ALTER TABLE node ADD COLUMN editor_id UUID NULL;
CREATE UNIQUE INDEX uq_node_layer_editor ON node(layer_id, editor_id) WHERE layer_id IS NOT NULL;
CREATE INDEX idx_node_layer ON node(layer_id);

ALTER TABLE edge ADD COLUMN layer_id BIGINT NULL REFERENCES map_layer(id) ON DELETE CASCADE;
ALTER TABLE edge ADD COLUMN editor_id UUID NULL;
ALTER TABLE edge ADD COLUMN editor_feature_id UUID NULL;
ALTER TABLE edge ADD COLUMN editor_segment_index INTEGER NULL;
CREATE INDEX idx_edge_layer ON edge(layer_id);
CREATE INDEX idx_edge_editor_feature ON edge(layer_id, editor_feature_id, editor_segment_index);

CREATE TABLE overlay_image (
  id          UUID PRIMARY KEY,
  layer_id    BIGINT NOT NULL REFERENCES map_layer(id) ON DELETE CASCADE,
  name        VARCHAR(255) NOT NULL,
  content_type VARCHAR(100) NOT NULL,
  content     BYTEA NOT NULL,
  content_hash VARCHAR(64) NOT NULL,
  size_bytes  BIGINT NOT NULL,
  opacity     DOUBLE PRECISION NOT NULL DEFAULT 1,
  scale       DOUBLE PRECISION NOT NULL DEFAULT 1,
  rotation    DOUBLE PRECISION NOT NULL DEFAULT 0,
  x           DOUBLE PRECISION NOT NULL DEFAULT 0,
  y           DOUBLE PRECISION NOT NULL DEFAULT 0,
  natural_width INTEGER NOT NULL DEFAULT 0,
  natural_height INTEGER NOT NULL DEFAULT 0,
  geo         JSONB NULL,
  created_at  TIMESTAMP NOT NULL DEFAULT now(),
  updated_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_overlay_image_layer ON overlay_image(layer_id);
