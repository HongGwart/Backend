-- Only manually registered R2 object keys are served. Images stay in R2 and URLs are never persisted.
CREATE TABLE place_photo (
    place_id UUID NOT NULL REFERENCES place(id),
    display_order INTEGER NOT NULL CHECK (display_order >= 0),
    object_key TEXT NOT NULL CHECK (object_key !~ '^[[:space:]]*$'),
    PRIMARY KEY (place_id, display_order),
    UNIQUE (place_id, object_key)
);
