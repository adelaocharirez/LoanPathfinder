package com.loanpathfinder.notification;

import com.loanpathfinder.audit.AuditLog;
import com.loanpathfinder.audit.AuditEvent;
import com.loanpathfinder.intake.IntakeService;
import com.loanpathfinder.persistence.ApplicationRepository;
import com.loanpathfinder.persistence.DecisionRecord;
import com.loanpathfinder.persistence.DecisionRepository;
import com.loanpathfinder.persistence.DecisionType;
import com.loanpathfinder.persistence.LoanApplication;
import com.loanpathfinder.scoring.ReasonRow;
import com.loanpathfinder.scoring.Recommendation;
import java.time.Clock;
import org.springframework.stereotype.Service;

/** Module: notification. Sends the decision email and retries failures (FR-009, NFR-007). */
@Service
public class DecisionNotifier {

    private final ApplicationRepository applications;
    private final DecisionRepository decisions;
    private final AuditLog auditLog;
    private final EmailGateway emailGateway;
    private final Clock clock;

    public DecisionNotifier(ApplicationRepository applications, DecisionRepository decisions, AuditLog auditLog,
                            EmailGateway emailGateway, Clock clock) {
        this.applications = applications;
        this.decisions = decisions;
        this.auditLog = auditLog;
        this.emailGateway = emailGateway;
        this.clock = clock;
    }

    /** Sends one email if the applicant gave an address and writes email_sent or email_failed to the audit log. */
    public NotificationResult notifyDecision(String applicationId) {
        LoanApplication app = applications.findById(applicationId).orElse(null);
        DecisionRecord decision = decisions.findByApplicationId(applicationId).orElse(null);
        if (app == null || decision == null || app.email() == null || app.email().isBlank()) {
            return new NotificationResult(applicationId, "SKIPPED");
        }
        try {
            emailGateway.send(app.email(), "Your Loan Pathfinder result", body(app, decision));
            log(app, "email_sent", null);
            return new NotificationResult(applicationId, "SENT");
        } catch (RuntimeException e) {
            // a failed email never undoes the decision (NFR-007)
            log(app, "email_failed", e.getMessage());
            return new NotificationResult(applicationId, "FAILED");
        }
    }

    private String body(LoanApplication app, DecisionRecord decision) {
        StringBuilder b = new StringBuilder()
                .append("Application: ").append(app.id()).append('\n')
                .append("Final outcome: ").append(label(decision.finalOutcome())).append('\n')
                .append(IntakeService.DISCLAIMER).append('\n');
        if (decision.finalOutcome() != Recommendation.LIKELY_QUALIFIED) {
            b.append("\nReasons:\n");
            for (ReasonRow r : app.reasons()) {
                b.append("- ").append(r.factor()).append(": yours ").append(r.applicantValue())
                        .append(", guideline ").append(r.guideline())
                        .append(r.metGuideline() ? " (meets it)" : " (doesn't meet it)").append('\n');
            }
            if (decision.decision() == DecisionType.OVERRIDE) {
                b.append("- Loan officer's note: ").append(decision.justification()).append('\n');
            }
        }
        return b.toString();
    }

    private void log(LoanApplication app, String action, String comment) {
        auditLog.append(new AuditEvent("system", app.id(), action, app.ruleSetVersion(), null, null, comment));
    }

    private static String label(Recommendation r) {
        return switch (r) {
            case LIKELY_QUALIFIED -> "Likely Qualified";
            case NEEDS_REVIEW -> "Needs Review";
            case UNLIKELY_QUALIFIED -> "Unlikely Qualified";
        };
    }

    /** Retries FAILED emails less than 24 hours old; returns how many were sent. */
    public int retryFailed() {
        throw new UnsupportedOperationException("Not implemented: DecisionNotifier.retryFailed");
    }
}
