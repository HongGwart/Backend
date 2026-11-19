package com.honggwart.map.infra.storage.dto;

import java.time.Instant;

/** A GET URL and the expiry returned by the same signing operation. */
public record PresignedPhotoUrl(String url, Instant expiresAt) {}
