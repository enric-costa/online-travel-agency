package com.ota.spike;

import com.ota.domain.FlightProvider;
import com.ota.domain.FlightSearch;
import java.time.Duration;
import java.util.List;

/**
 * Test-only seam for the concurrency spike (spec 003, requirement 6.5). Not shipped.
 *
 * <p>Each implementation queries every provider concurrently and waits until one shared deadline.
 */
interface AggregationStrategy extends AutoCloseable {

    String name();

    /** @return how many providers answered before the deadline; never throws because of a provider */
    int search(List<FlightProvider> providers, FlightSearch search, Duration timeout) throws InterruptedException;

    /** Provider calls that have started and not yet returned, whatever thread they run on. */
    int callsInFlight();

    /** Worker threads of a bounded pool that are currently executing a task, or 0 when there is no pool. */
    int busyPoolThreads();

    @Override
    void close();
}
