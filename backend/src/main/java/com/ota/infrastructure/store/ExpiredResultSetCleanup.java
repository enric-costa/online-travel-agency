package com.ota.infrastructure.store;

import java.time.Clock;
import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.scheduling.annotation.Scheduled;

/** Periodically deletes result sets that expired more than the stale window ago (and, by cascade, their offers). A failure is logged and retried at the next run. */
public class ExpiredResultSetCleanup {

    private static final Logger LOG = Logger.getLogger(ExpiredResultSetCleanup.class.getName());

    private final PostgresResultStore store;
    private final Clock clock;
    private final Duration staleWindow;

    public ExpiredResultSetCleanup(PostgresResultStore store, Clock clock, Duration staleWindow) {
        this.store = store;
        this.clock = clock;
        this.staleWindow = staleWindow;
    }

    @Scheduled(fixedDelayString = "${result-store.cleanup-interval}")
    public void run() {
        try {
            int deleted = store.deleteExpired(clock.instant().minus(staleWindow));
            if (deleted > 0) {
                LOG.info("Deleted " + deleted + " expired result sets");
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Deleting expired result sets failed, retrying at the next interval", e);
        }
    }
}
