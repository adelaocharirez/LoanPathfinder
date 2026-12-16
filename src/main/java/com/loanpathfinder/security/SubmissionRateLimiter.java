package com.loanpathfinder.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Module: security. At most 20 submissions per IP address per rolling hour (NFR-005). */
@Component
public class SubmissionRateLimiter {

    private static final int LIMIT = 20;
    private static final Duration WINDOW = Duration.ofHours(1);

    private final Clock clock;
    private final Map<String, List<Instant>> submissions = new ConcurrentHashMap<>();

    public SubmissionRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Records one submission, or throws RateLimitExceededException if this would be the 21st in the last hour. */
    public synchronized void checkAndRecord(String clientIp) {
        Instant now = clock.instant();
        List<Instant> recent = submissions.computeIfAbsent(clientIp, ip -> new ArrayList<>());
        recent.removeIf(t -> !t.isAfter(now.minus(WINDOW)));
        if (recent.size() >= LIMIT) {
            throw new RateLimitExceededException();
        }
        recent.add(now);
    }
}
