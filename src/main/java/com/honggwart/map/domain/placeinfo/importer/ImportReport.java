package com.honggwart.map.domain.placeinfo.importer;

import java.util.List;

public record ImportReport(
        boolean valid,
        boolean applied,
        int inserts,
        int updates,
        int unchanged,
        List<Issue> errors,
        List<Issue> warnings) {
    public record Issue(String record, String code, String message) {}
}
