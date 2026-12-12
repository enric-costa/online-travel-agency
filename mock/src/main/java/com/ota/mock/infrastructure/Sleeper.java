package com.ota.mock.infrastructure;

/** Waits for a number of milliseconds; a seam so tests can record delays instead of waiting. */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis) throws InterruptedException;
}
