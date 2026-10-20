-- Reference points are not graph nodes and must survive regular snapshot saves.
ALTER TABLE overlay_image ADD CONSTRAINT uq_overlay_image_layer_id UNIQUE (layer_id, id);

CREATE TABLE floor_plan_corners (
    layer_id BIGINT PRIMARY KEY REFERENCES map_layer(id) ON DELETE CASCADE,
    image_id UUID NOT NULL,
    corner1_longitude DOUBLE PRECISION NOT NULL CHECK (corner1_longitude BETWEEN -180 AND 180),
    corner1_latitude DOUBLE PRECISION NOT NULL CHECK (corner1_latitude BETWEEN -90 AND 90),
    corner2_longitude DOUBLE PRECISION NOT NULL CHECK (corner2_longitude BETWEEN -180 AND 180),
    corner2_latitude DOUBLE PRECISION NOT NULL CHECK (corner2_latitude BETWEEN -90 AND 90),
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    updated_at TIMESTAMP NOT NULL DEFAULT now(),
    CONSTRAINT fk_floor_plan_corners_image FOREIGN KEY (layer_id, image_id)
        REFERENCES overlay_image(layer_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_floor_plan_corners_distinct CHECK (
        corner1_longitude <> corner2_longitude OR corner1_latitude <> corner2_latitude)
);
