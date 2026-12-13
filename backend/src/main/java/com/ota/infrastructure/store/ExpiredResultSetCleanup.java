package com.ota.infrastructure.store;

import java.time.Clock;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.scheduling.annotation.Scheduled;

/** Periodically deletes expired result sets (and, by cascade, their offers). A failure is logged and retried at the next run. */
public class ExpiredResultSetCleanup {

    private static final Logger LOG = Logger.getLogger(ExpiredResultSetCleanup.class.getName());

    private final PostgresResultStore store;
    private final Clock clock;

    public ExpiredResultSetCleanup(PostgresResultStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${result-store.cleanup-interval}")
    public void run() {
        try {
            int deleted = store.deleteExpired(clock.instant());
            if (deleted > 0) {
                LOG.info("Deleted " + deleted + " expired result sets");
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Deleting expired result sets failed, retrying at the next interval", e);
        }
    }
}
