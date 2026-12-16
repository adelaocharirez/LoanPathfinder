package com.loanpathfinder.persistence;

import com.loanpathfinder.scoring.RuleSet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** Module: persistence. Saves and loads data. */
@Repository
public class DecisionRepository {

    private final Map<String, DecisionRecord> decisions = new ConcurrentHashMap<>();

    /** Fails if a decision already exists for the application (unique application_id). */
    public DecisionRecord insert(DecisionRecord decision) {
        if (decisions.putIfAbsent(decision.applicationId(), decision) != null) {
            throw new IllegalStateException("Decision already exists for " + decision.applicationId());
        }
        return decision;
    }

    public Optional<DecisionRecord> findByApplicationId(String applicationId) {
        return Optional.ofNullable(decisions.get(applicationId));
    }
}
