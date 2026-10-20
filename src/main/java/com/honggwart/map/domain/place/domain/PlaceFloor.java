package com.honggwart.map.domain.place.domain;

/** An actual access floor, derived from physical doors rather than stored a second time. */
public record PlaceFloor(String floor, int floorOrder) {}
