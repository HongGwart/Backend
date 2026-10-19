package com.honggwart.map.domain.routing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.instruction.StepType;

/**
 * 경로 요약의 실내 비율과 엘리베이터 혼잡 표시 (API.md §2).
 *
 * <p>그래프: 1 →(실외 420m)→ 2 →(실내 엘리베이터 30m, 1층 → 3층)→ 3.
 * 엘리베이터까지 420m는 350초라, 8:45에 출발하면 8:50:50에 도착한다.
 */
class RouteSummaryIndicatorsTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final NodeRepository nodes = mock(NodeRepository.class);
    private GraphRegistry registry;

    @BeforeEach
    void setUp() {
        Node outside = Node.builder().id(1L).nodeType(NodeType.WAYPOINT).floor(1).lat(37.550).lng(126.920).build();
        Node lobby = Node.builder().id(2L).nodeType(NodeType.WAYPOINT).floor(1).lat(37.554).lng(126.920).build();
        Node upstairs = Node.builder().id(3L).nodeType(NodeType.WAYPOINT).floor(3).lat(37.554).lng(126.920).build();
        Edge walk = Edge.builder().id(10L).fromNode(outside).toNode(lobby).weight(420)
                .edgeType(EdgeType.OUTDOOR_PATH).indoor(false).bidirectional(true).build();
        Edge elevator = Edge.builder().id(11L).fromNode(lobby).toNode(upstairs).weight(30)
                .edgeType(EdgeType.ELEVATOR).indoor(true).bidirectional(true).build();

        EdgeRepository edges = mock(EdgeRepository.class);
        when(nodes.findAllTraversable()).thenReturn(List.of(outside, lobby, upstairs));
        when(nodes.findAllByNodeType(NodeType.SYMBOLIC)).thenReturn(List.of());
        when(edges.findAllWithNodes()).thenReturn(List.of(walk, elevator));
        when(nodes.findById(1L)).thenReturn(Optional.of(outside));
        when(nodes.findById(3L)).thenReturn(Optional.of(upstairs));

        registry = new GraphRegistry(new GraphLoader(nodes, edges));
        registry.reload();
    }

    @Test
    @DisplayName("실내 비율은 전체 거리 중 실내 간선 거리를 반올림한 정수다 (30 / 450 = 6.67% → 7)")
    void indoorPercentIsRoundedShareOfIndoorDistance() {
        RouteResult route = route(1, 3, LocalDateTime.of(2026, 10, 5, 10, 20));

        assertThat(route.summary().distanceMeters()).isEqualTo(450.0);
        assertThat(route.summary().indoorPercent()).isEqualTo(7);
    }

    @Test
    @DisplayName("출발지 = 목적지면 거리가 0이므로 실내 비율도 0이다")
    void indoorPercentIsZeroWhenThereIsNoDistance() {
        RouteResult route = route(1, 1, LocalDateTime.of(2026, 10, 5, 8, 55));

        assertThat(route.summary().indoorPercent()).isZero();
        assertThat(route.summary().elevatorCongested()).isFalse();
    }

    @Test
    @DisplayName("엘리베이터 도착 예상 시각이 혼잡 시간대면 요약과 step에 모두 표시한다")
    void marksCongestionWhenArrivingInWindow() {
        // 8:45 요청이지만 엘리베이터에는 8:50:50에 도착한다.
        RouteResult route = route(1, 3, LocalDateTime.of(2026, 10, 5, 8, 45));

        assertThat(route.summary().elevatorCongested()).isTrue();
        assertThat(elevatorStep(route).meta().congested()).isTrue();
    }

    @Test
    @DisplayName("혼잡 시간대가 아니면 표시하지 않는다")
    void noCongestionOutsideWindow() {
        RouteResult route = route(1, 3, LocalDateTime.of(2026, 10, 5, 10, 20));

        assertThat(route.summary().elevatorCongested()).isFalse();
        assertThat(elevatorStep(route).meta().congested()).isFalse();
    }

    @Test
    @DisplayName("주말에는 같은 시각이어도 혼잡으로 보지 않는다")
    void noCongestionOnWeekend() {
        RouteResult route = route(1, 3, LocalDateTime.of(2026, 10, 3, 8, 45));

        assertThat(route.summary().elevatorCongested()).isFalse();
    }

    private RouteResult route(long from, long to, LocalDateTime now) {
        Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
        return new RouteService(registry, nodes, clock)
                .route(from, to, Set.of(RoutingMode.SHORTEST)).getFirst();
    }

    private static RouteStep elevatorStep(RouteResult route) {
        return route.steps().stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE)
                .findFirst().orElseThrow();
    }
}
