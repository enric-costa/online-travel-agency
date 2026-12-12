package com.ota.mock.infrastructure;

import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.ota.mock.domain.FaultDecision;
import com.ota.mock.domain.FaultPolicy;

/**
 * Numbers each search request without gaps, asks the {@link FaultPolicy} for its decision and
 * applies the delay. The caller answers the outcome.
 */
public class FaultInjector {

    private static final Logger LOG = LoggerFactory.getLogger(FaultInjector.class);

    private final FaultPolicy policy;
    private final Sleeper sleeper;
    private final AtomicLong counter = new AtomicLong();

    public FaultInjector(FaultPolicy policy, Sleeper sleeper) {
        this.policy = policy;
        this.sleeper = sleeper;
    }

    /** Takes the next request number, sleeps the decided delay and returns the decision. */
    public FaultDecision next() {
        long requestNumber = counter.incrementAndGet();
        FaultDecision decision = policy.decide(requestNumber);
        LOG.debug("Request {}: delay {} ms, outcome {}", requestNumber, decision.delayMillis(),
                decision.failure() ? "failure" : "success");
        try {
            sleeper.sleep(decision.delayMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while delaying request " + requestNumber, e);
        }
        return decision;
    }
}
