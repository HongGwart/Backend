-- Existing images, graph identities and edge costs are preserved.
ALTER TABLE map_layer ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'FLOOR_PLAN';
ALTER TABLE map_layer ALTER COLUMN building_node_id DROP NOT NULL;
ALTER TABLE map_layer ALTER COLUMN floor DROP NOT NULL;
ALTER TABLE map_layer ADD COLUMN default_location JSONB NOT NULL DEFAULT '{}';
UPDATE map_layer SET default_location = jsonb_build_object(
  'buildingNodeId', building_node_id, 'floor', floor, 'floorOrder', floor_order);
ALTER TABLE map_layer ADD CONSTRAINT ck_map_layer_kind CHECK (
  (kind = 'FLOOR_PLAN' AND building_node_id IS NOT NULL AND floor IS NOT NULL)
  OR (kind = 'SHARED_PATHS' AND building_node_id IS NULL AND floor IS NULL));

CREATE TABLE map_layer_location (
  id BIGSERIAL PRIMARY KEY,
  layer_id BIGINT NOT NULL REFERENCES map_layer(id) ON DELETE CASCADE,
  building_node_id BIGINT NOT NULL REFERENCES node(id),
  floor VARCHAR(20) NOT NULL,
  floor_order INTEGER NOT NULL,
  UNIQUE(layer_id, building_node_id, floor)
);
INSERT INTO map_layer_location(layer_id, building_node_id, floor, floor_order)
SELECT id, building_node_id, floor, floor_order FROM map_layer;

-- The source of a legacy cost cannot be inferred reliably. Preserve it until
-- an editor explicitly opts into coordinate-derived distance.
ALTER TABLE edge ADD COLUMN weight_mode VARCHAR(10) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE edge ADD CONSTRAINT ck_edge_weight_mode CHECK (weight_mode IN ('AUTO', 'MANUAL'));
