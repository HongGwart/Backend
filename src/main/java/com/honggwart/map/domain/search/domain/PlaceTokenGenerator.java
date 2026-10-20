package com.honggwart.map.domain.search.domain;

import com.honggwart.map.domain.place.domain.PlaceView;
import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Canonical place data generates tokens; physical door count never multiplies a token. */
public final class PlaceTokenGenerator {
    private PlaceTokenGenerator() {}

    public static List<String> generate(PlaceView place, Collection<String> memberAliases,
                                        Collection<String> buildingNames) {
        if (!place.searchable() || !"ACTIVE".equals(place.status())) return List.of();
        Set<String> tokens = new LinkedHashSet<>();
        add(tokens, place.displayName());
        place.aliases().forEach(value -> add(tokens, value));
        memberAliases.forEach(value -> add(tokens, value));
        String room = normalize(place.roomNumber());
        if (!"BUILDING".equals(place.kind()) && room != null) {
            for (String value : buildingNames) {
                String building = normalize(value);
                if (building == null) continue;
                add(tokens, building + " " + room + "호");
                add(tokens, building + room + "호");
                add(tokens, building + " " + room);
                add(tokens, building + room);
            }
            add(tokens, room + "호");
            add(tokens, room);
        }
        return List.copyOf(tokens);
    }

    private static void add(Set<String> tokens, String value) {
        String normalized = normalize(value);
        if (normalized != null) tokens.add(normalized);
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) return null;
        return Normalizer.normalize(value.trim().replaceAll(" +", " "), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT);
    }
}
