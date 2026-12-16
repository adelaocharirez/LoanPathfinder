package com.loanpathfinder.review;

import com.loanpathfinder.audit.AuditLog;
import com.loanpathfinder.notification.DecisionNotifier;
import com.loanpathfinder.persistence.ApplicationRepository;
import com.loanpathfinder.persistence.DecisionRecord;
import com.loanpathfinder.persistence.DecisionRepository;
import com.loanpathfinder.persistence.ApplicationStatus;
import com.loanpathfinder.persistence.LoanApplication;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/** Module: review. Runs the review queue and records one decision per application (FR-004, FR-005). */
@Service
public class ReviewService {

    private static final int PAGE_SIZE = 25;

    private final ApplicationRepository applications;
    private final DecisionRepository decisions;
    private final AuditLog auditLog;
    private final DecisionNotifier notifier;
    private final Clock clock;

    public ReviewService(ApplicationRepository applications, DecisionRepository decisions, AuditLog auditLog,
                         DecisionNotifier notifier, Clock clock) {
        this.applications = applications;
        this.decisions = decisions;
        this.auditLog = auditLog;
        this.notifier = notifier;
        this.clock = clock;
    }

    /** Matching applications, oldest first by default (FR-004). */
    public QueuePage listQueue(QueueQuery query) {
        ApplicationStatus status = query.status() == null ? ApplicationStatus.PENDING : query.status();
        List<QueueRow> matching = applications.findAll().stream()
                .filter(a -> a.status() == status)
                .sorted(Comparator.comparing(LoanApplication::submittedAt))
                .map(a -> new QueueRow(a.id(), a.submittedAt(), a.recommendation(), a.principalReason(), a.status()))
                .toList();
        int page = Math.max(1, query.page());
        int from = Math.min((page - 1) * PAGE_SIZE, matching.size());
        int to = Math.min(from + PAGE_SIZE, matching.size());
        return new QueuePage(matching.subList(from, to), page, matching.size());
    }

    /** Inputs, scoring breakdown, decision, and audit trail for one application (FR-005). */
    public CaseView getCase(String applicationId) {
        LoanApplication application = applications.findById(applicationId)
                .orElseThrow(() -> new CaseNotFoundException(applicationId));
        DecisionRecord decision = decisions.findByApplicationId(applicationId).orElse(null);
        return new CaseView(application, decision, auditLog.trail(applicationId));
    }

    /**
     * Saves the decision, updates the status, and writes the audit entry in one transaction,
     * then asks DecisionNotifier to send the email after commit (FR-005, FR-006, FR-009).
     */
    public DecisionRecord recordDecision(String applicationId, DecisionRequest request, String officerId) {
        throw new UnsupportedOperationException("Not implemented: ReviewService.recordDecision");
    }
}
