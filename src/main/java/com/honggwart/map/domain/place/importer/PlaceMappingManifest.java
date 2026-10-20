package com.honggwart.map.domain.place.importer;

import java.util.Map;
import java.util.UUID;

import com.honggwart.map.domain.place.application.PlaceCommands.ChangeSet;

/** Explicit, reviewed existing-node mappings. This format never generates or merges graph nodes. */
public record PlaceMappingManifest(UUID manifestId, int schemaVersion, String baselineFingerprint,
                                   ChangeSet changes, Map<Long, Long> layerRevisions,
                                   Map<UUID, String> reviewEvidence) {}
