package com.honggwart.map.domain.routing.application;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

/**
 * 인메모리 그래프 보관소 (ROUTING.md §3).
 *
 * <p>기동 시 한 번 적재하고 요청마다 공유한다. 모드 차이는 {@code WeightPolicy} 배수를 적용하는
 * 시점에만 생기므로 <b>그래프는 모드와 무관하게 공유</b>되며, 요청당 적재 비용은 0이다.
 *
 * <p>스냅샷 참조를 통째로 교체하는 방식이라 재빌드 중에도 진행 중인 탐색은 낡았지만 일관된
 * 그래프를 계속 본다. 캠퍼스 규모(노드 수천 이하)에서 재빌드는 ms~수십 ms다.
 */
@Component
@EnableScheduling
public class GraphRegistry implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(GraphRegistry.class);

    private final GraphLoader loader;
    private volatile GraphSnapshot snapshot = GraphSnapshot.empty();
    private volatile ReloadStatus reloadStatus = new ReloadStatus(0, null, null, false, 0);

    public record ReloadStatus(long generation, Instant loadedAt, Instant failedAt,
                               boolean retryPending, int consecutiveFailures) {}

    public GraphRegistry(GraphLoader loader) {
        this.loader = loader;
    }

    @Override
    public void run(ApplicationArguments args) {
        reload();
    }

    /**
     * 노드·간선 변경 커밋 후 그래프를 다시 만든다 (API.md §3 동기화 트리거).
     *
     * <p>커밋 후에 거는 이유는 색인과 같다 — 롤백된 변경이 인메모리 그래프에만 남으면
     * DB와 그래프가 어긋나고, 그 불일치는 재기동 전까지 지속된다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onGraphChanged(GraphChangedEvent event) {
        try {
            reload();
        } catch (Exception exception) {
            log.error("그래프 재적재 실패. /api/admin/graph/reload로 복구할 수 있습니다.", exception);
        }
    }

    /** 전체 재빌드. 관리자 API의 노드·간선 변경 커밋 후 이벤트로 호출된다(API.md §3). */
    public synchronized void reload() {
        long startedAt = System.nanoTime();
        try {
            GraphSnapshot loaded = loader.load();
            this.snapshot = loaded;
            reloadStatus = new ReloadStatus(reloadStatus.generation() + 1, Instant.now(), null, false, 0);
            log.info("그래프 적재 완료: 노드 {}개, 간선 {}개, 장소 {}개 ({}ms)",
                    loaded.nodeCount(), loaded.edgeCount(), loaded.placeCount(),
                    (System.nanoTime() - startedAt) / 1_000_000);
        } catch (RuntimeException exception) {
            reloadStatus = new ReloadStatus(reloadStatus.generation(), reloadStatus.loadedAt(),
                    Instant.now(), true, reloadStatus.consecutiveFailures() + 1);
            throw exception;
        }
    }

    /** Retry only failed publications; a failed build never replaces the last complete snapshot. */
    @Scheduled(fixedDelayString = "${app.graph.reload-retry-delay-ms:30000}")
    public synchronized void retryFailedReload() {
        if (!reloadStatus.retryPending()) return;
        try {
            reload();
        } catch (RuntimeException exception) {
            log.error("그래프 재적재 재시도 실패. 다음 주기에 다시 시도합니다.", exception);
        }
    }

    public ReloadStatus reloadStatus() {
        return reloadStatus;
    }

    public GraphSnapshot snapshot() {
        return snapshot;
    }
}
