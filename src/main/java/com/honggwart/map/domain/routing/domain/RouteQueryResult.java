package com.honggwart.map.domain.routing.domain;

import java.util.List;

/** Empty successful same-place results are distinct from an unsuccessful route search. */
public sealed interface RouteQueryResult {
    record SamePlace() implements RouteQueryResult {}

    record RoutesFound(List<RouteResult> routes) implements RouteQueryResult {
        public RoutesFound {
            routes = List.copyOf(routes);
        }
    }
}
