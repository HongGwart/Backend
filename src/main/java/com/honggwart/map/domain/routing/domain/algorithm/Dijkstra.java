package com.honggwart.map.domain.routing.domain.algorithm;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * 다중 출발 / 다중 도착 Dijkstra (ROUTING.md §4).
 *
 * <p><b>가상 노드를 실제로 만들지 않는다.</b> 문서는 가상 시작·종료 노드에 0비용 간선을 다는
 * 기법을 설명하지만, "모든 source를 거리 0으로 큐에 넣고 target 집합에 처음 닿으면 종료"하는 것이
 * 그와 <b>수학적으로 동일</b>하다(0비용 간선은 거리를 바꾸지 않으므로). 음수 id sentinel을 그래프에
 * 끼워 넣지 않아도 되어 인접 리스트를 건드릴 필요가 없고, 잘라내기(문서 §4의 4단계)도 불필요해진다.
 *
 * <p><b>edgePath를 완화 시점에 기록하는 것이 핵심이다.</b> 같은 노드 쌍을 잇는 평행 간선(계단과
 * 엘리베이터)이 실제로 존재하므로 노드열만으로는 어느 간선을 지났는지 복원할 수 없다.
 * StepExtractor의 실내/실외 판정과 {@code transport}·{@code road} 산출이 전부 이 값에 의존한다.
 */
public final class Dijkstra {

    private Dijkstra() {
    }

    /**
     * 탐색 결과.
     *
     * @param nodePath    지나간 노드 id 열
     * @param edgePath    실제로 통과한 간선 id 열. 길이는 {@code nodePath.size() - 1}이며
     *                    {@code edgePath[i]}가 {@code nodePath[i] → nodePath[i+1]} 구간의 간선이다.
     * @param totalCost   모드 배수가 적용된 탐색 비용(거리가 아니다 — 거리는 raw weight 합).
     * @param usedSource  실제로 사용된 출발 노드
     * @param usedTarget  실제로 사용된 도착 노드
     */
    public record Result(
            List<Long> nodePath,
            List<Long> edgePath,
            double totalCost,
            long usedSource,
            long usedTarget
    ) {
    }

    public static Optional<Result> search(GraphSnapshot graph,
                                          Collection<Long> sources,
                                          Collection<Long> targets,
                                          RoutingMode mode) {
        Set<Long> targetSet = new HashSet<>(targets);
        Map<Long, Double> dist = new HashMap<>();
        Map<Long, Step> previous = new HashMap<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>();

        for (Long source : sources) {
            // 그래프에 없는 노드(SYMBOLIC 등)는 출발점이 될 수 없다.
            if (!graph.contains(source)) {
                continue;
            }
            // 출발 노드가 곧 도착 노드면 비용 0으로 즉시 성립한다.
            if (targetSet.contains(source)) {
                return Optional.of(new Result(List.of(source), List.of(), 0.0, source, source));
            }
            dist.put(source, 0.0);
            queue.add(new QueueEntry(0.0, source));
        }

        while (!queue.isEmpty()) {
            QueueEntry entry = queue.poll();
            long current = entry.nodeId();
            // 큐에 남아 있는 낡은 항목은 버린다(decrease-key 대용).
            if (entry.cost() > dist.getOrDefault(current, Double.POSITIVE_INFINITY) + 1e-9) {
                continue;
            }
            if (targetSet.contains(current)) {
                return Optional.of(reconstruct(current, entry.cost(), previous));
            }
            for (EdgeRef edge : graph.neighbors(current)) {
                double next = entry.cost() + WeightPolicy.cost(edge.weight(), edge.edgeType(), mode);
                long neighbor = edge.toNodeId();
                if (next < dist.getOrDefault(neighbor, Double.POSITIVE_INFINITY) - 1e-9) {
                    dist.put(neighbor, next);
                    // 완화 시점에 "어느 간선으로 왔는지"를 함께 기록한다. 평행 간선 복원의 유일한 근거.
                    previous.put(neighbor, new Step(current, edge.edgeId()));
                    queue.add(new QueueEntry(next, neighbor));
                }
            }
        }
        return Optional.empty();
    }

    private static Result reconstruct(long target, double totalCost, Map<Long, Step> previous) {
        List<Long> nodePath = new ArrayList<>();
        List<Long> edgePath = new ArrayList<>();
        long cursor = target;
        nodePath.add(cursor);
        while (previous.containsKey(cursor)) {
            Step step = previous.get(cursor);
            edgePath.add(step.edgeId());
            cursor = step.previousNodeId();
            nodePath.add(cursor);
        }
        Collections.reverse(nodePath);
        Collections.reverse(edgePath);
        return new Result(List.copyOf(nodePath), List.copyOf(edgePath), totalCost, nodePath.getFirst(), target);
    }

    private record Step(long previousNodeId, long edgeId) {
    }

    private record QueueEntry(double cost, long nodeId) implements Comparable<QueueEntry> {
        @Override
        public int compareTo(QueueEntry other) {
            return Double.compare(cost, other.cost);
        }
    }
}
