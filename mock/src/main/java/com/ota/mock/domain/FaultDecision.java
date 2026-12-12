package com.ota.mock.domain;

/** What the mock does with one search request: wait {@code delayMillis}, then fail or succeed. */
public record FaultDecision(long delayMillis, boolean failure) {}
