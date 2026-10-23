package com.honggwart.map.domain.routing.domain.instruction;

/** 안내 step 종류 (ROUTING.md §5 · API.md §2). */
public enum StepType {
    DEPART,
    TURN_LEFT,
    TURN_RIGHT,
    ENTER_BUILDING,
    EXIT_BUILDING,
    FLOOR_CHANGE,
    WALK,
    ARRIVE
}
