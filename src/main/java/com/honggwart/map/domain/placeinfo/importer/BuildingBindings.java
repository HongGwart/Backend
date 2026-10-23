package com.honggwart.map.domain.placeinfo.importer;

import java.util.Map;

/** Environment-specific, explicitly reviewed IDs; never inferred from a fuzzy name. */
public record BuildingBindings(Map<String, Long> buildings) {}
