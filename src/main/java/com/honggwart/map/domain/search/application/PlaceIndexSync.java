package com.honggwart.map.domain.search.application;

import com.honggwart.map.domain.place.domain.event.PlaceChangedEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Transaction-bound writes are indexed only after commit; failures survive process restarts. */
@Component
public class PlaceIndexSync {
    private static final Logger log = LoggerFactory.getLogger(PlaceIndexSync.class);
    private final PlaceSearchIndexer indexer;
    private final SearchIndexFailures failures;
    private final boolean enabled;

    public PlaceIndexSync(PlaceSearchIndexer indexer, SearchIndexFailures failures,
                          @Value("${app.places.enabled:false}") boolean enabled) {
        this.indexer = indexer;
        this.failures = failures;
        this.enabled = enabled;
    }

    public int rebuild() {
        try {
            return indexer.rebuild();
        } catch (RuntimeException failure) {
            record(SearchIndexFailures.FULL_REBUILD, failure);
            throw failure;
        }
    }

    public void nodeChanged(long nodeId) {
        try { indexer.updateNode(nodeId); }
        catch (RuntimeException failure) { record(SearchIndexFailures.FULL_REBUILD, failure); }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void changed(PlaceChangedEvent event) {
        if (enabled) event.placeIds().forEach(this::update);
    }

    @Scheduled(fixedDelayString = "${app.places.search-retry-delay-ms:30000}",
            initialDelayString = "${app.places.search-retry-delay-ms:30000}")
    public void retry() {
        if (!enabled) return;
        try {
            for (UUID id : failures.pending()) {
                if (SearchIndexFailures.FULL_REBUILD.equals(id)) {
                    rebuild();
                    return;
                }
                update(id);
            }
        } catch (RuntimeException failure) {
            log.warn("Place search retry postponed: {}", failure.getClass().getSimpleName());
        }
    }

    public boolean available() { return indexer.available(); }

    private void update(UUID id) {
        try {
            indexer.update(id);
        } catch (RuntimeException failure) { record(id, failure); }
    }

    private void record(UUID id, RuntimeException failure) {
        log.error("Place search synchronization failed: placeId={}, error={}", id, failure.getClass().getSimpleName());
        try { failures.record(id, failure); }
        catch (RuntimeException recordingFailure) {
            log.error("Place search failure could not be recorded: placeId={}, error={}",
                    id, recordingFailure.getClass().getSimpleName());
        }
    }
}
