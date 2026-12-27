package app.jewel.web;

import app.jewel.shared.error.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** At most 120 requests a minute from one session. Counted in this server copy only (spec 6.5). */
class SessionRateLimit {

    private static final int MAX = 120;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final Map<UUID, Window> windows = new ConcurrentHashMap<>();
    private volatile Instant lastSweep = Instant.MIN;

    SessionRateLimit(Clock clock) {
        this.clock = clock;
    }

    void count(UUID sessionId) {
        Instant now = clock.instant();
        sweep(now);
        Window w = windows.compute(sessionId, (id, old) ->
                old == null || over(old, now) ? new Window(now, 1) : new Window(old.start(), old.count() + 1));
        if (w.count() > MAX) {
            Duration wait = Duration.between(now, w.start().plus(WINDOW));
            throw new ApiException(429, "TOO_MANY_REQUESTS",
                    Map.of("retryAfterSeconds", (int) wait.plusMillis(999).toSeconds()));
        }
    }

    /** Forgets sessions that stopped calling. */
    private void sweep(Instant now) {
        if (lastSweep.isBefore(now.minus(WINDOW))) {
            lastSweep = now;
            windows.values().removeIf(w -> over(w, now));
        }
    }

    private static boolean over(Window w, Instant now) {
        return !w.start().plus(WINDOW).isAfter(now);
    }
}
