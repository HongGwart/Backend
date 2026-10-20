package com.honggwart.map.domain.routing.application;

import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class GraphRegistryRecoveryTest {
    @Test
    void failedReloadKeepsTheWholePreviousSnapshotAndRetryPublishesTheNext() {
        GraphSnapshot original = graph(1), next = graph(2);
        GraphLoader loader = mock(GraphLoader.class);
        when(loader.load()).thenReturn(original).thenThrow(new IllegalStateException("invalid membership")).thenReturn(next);
        GraphRegistry registry = new GraphRegistry(loader);
        registry.reload();
        registry.onGraphChanged(new GraphChangedEvent());

        assertThat(registry.snapshot()).isSameAs(original);
        assertThat(registry.reloadStatus().generation()).isEqualTo(1);
        assertThat(registry.reloadStatus().retryPending()).isTrue();
        assertThat(registry.reloadStatus().failedAt()).isNotNull();
        assertThat(registry.reloadStatus().consecutiveFailures()).isEqualTo(1);

        registry.retryFailedReload();
        assertThat(registry.snapshot()).isSameAs(next);
        assertThat(registry.reloadStatus().generation()).isEqualTo(2);
        assertThat(registry.reloadStatus().retryPending()).isFalse();
        assertThat(registry.reloadStatus().failedAt()).isNull();
        registry.retryFailedReload();
        verify(loader, times(3)).load();
    }

    @Test
    void overlappingReloadsLoadAndPublishInSequence() throws Exception {
        GraphSnapshot original = graph(1), next = graph(2);
        CountDownLatch firstEntered = new CountDownLatch(1), releaseFirst = new CountDownLatch(1);
        CountDownLatch secondRequested = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        GraphLoader loader = mock(GraphLoader.class);
        when(loader.load()).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                firstEntered.countDown();
                if (!releaseFirst.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                return original;
            }
            return next;
        });
        GraphRegistry registry = new GraphRegistry(loader);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(registry::reload);
            try {
                assertThat(firstEntered.await(5, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(() -> {
                    secondRequested.countDown();
                    registry.reload();
                });
                assertThat(secondRequested.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(calls.get()).isEqualTo(1);
                releaseFirst.countDown();
                first.get(5, TimeUnit.SECONDS);
                second.get(5, TimeUnit.SECONDS);
                assertThat(registry.snapshot()).isSameAs(next);
                assertThat(registry.reloadStatus().generation()).isEqualTo(2);
            } finally {
                releaseFirst.countDown();
            }
        }
    }

    private static GraphSnapshot graph(long id) {
        return GraphSnapshot.of(List.of(node(id, 37.55, 126.92, 1)), List.of(), List.of());
    }
}
