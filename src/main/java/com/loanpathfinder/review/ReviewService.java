package com.loanpathfinder.review;

import com.loanpathfinder.audit.AuditLog;
import com.loanpathfinder.notification.DecisionNotifier;
import com.loanpathfinder.persistence.ApplicationRepository;
import com.loanpathfinder.persistence.DecisionRecord;
import com.loanpathfinder.persistence.DecisionRepository;
import com.loanpathfinder.persistence.ApplicationStatus;
import com.loanpathfinder.persistence.DecisionType;
import com.loanpathfinder.persistence.LoanApplication;
import com.loanpathfinder.audit.AuditEvent;
import com.loanpathfinder.scoring.Recommendation;
import java.time.LocalDate;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/** Module: review. Runs the review queue and records one decision per application (FR-004, FR-005). */
@Service
public class ReviewService {

    private static final int PAGE_SIZE = 25;
    private static final int MIN_JUSTIFICATION = 10;
    private static final int MAX_TEXT = 1000;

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
        Comparator<LoanApplication> order = "recommendation".equals(query.sort())
                ? Comparator.comparing(LoanApplication::recommendation).thenComparing(LoanApplication::submittedAt)
                : Comparator.comparing(LoanApplication::submittedAt);
        List<QueueRow> matching = applications.findAll().stream()
                .filter(a -> a.status() == status)
                .filter(a -> query.recommendation() == null || a.recommendation() == query.recommendation())
                .filter(a -> query.from() == null || !dateOf(a).isBefore(query.from()))
                .filter(a -> query.to() == null || !dateOf(a).isAfter(query.to()))
                .filter(a -> query.applicationIdSearch() == null
                        || a.id().toUpperCase().contains(query.applicationIdSearch().trim().toUpperCase()))
                .sorted(order)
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
        DecisionRecord record;
        synchronized (this) {
            LoanApplication app = applications.findById(applicationId)
                    .orElseThrow(() -> new CaseNotFoundException(applicationId));
            if (app.status() != ApplicationStatus.PENDING || decisions.findByApplicationId(applicationId).isPresent()) {
                throw new CaseAlreadyDecidedException(applicationId);
            }
            record = buildDecision(app, request, officerId);
            decisions.insert(record);
            ApplicationStatus status = record.decision() == DecisionType.CONFIRM
                    ? ApplicationStatus.CONFIRMED : ApplicationStatus.OVERRIDDEN;
            applications.save(new LoanApplication(app.id(), app.submittedAt(), app.annualIncome(), app.monthlyDebt(),
                    app.creditScore(), app.loanAmount(), app.termMonths(), app.email(), app.dtiPercent(),
                    app.creditBand(), app.recommendation(), app.reasons(), app.principalReason(),
                    app.ruleSetVersion(), status, app.version() + 1));
            String comment = record.decision() == DecisionType.OVERRIDE ? record.justification() : record.note();
            auditLog.append(new AuditEvent(officerId, app.id(), record.decision().name().toLowerCase(),
                    app.ruleSetVersion(), app.recommendation().name(), record.finalOutcome().name(), comment));
        }
        notifier.notifyDecision(applicationId);
        return record;
    }

    private DecisionRecord buildDecision(LoanApplication app, DecisionRequest request, String officerId) {
        if (request == null || request.decision() == null) {
            throw new InvalidDecisionException("decision", "Choose confirm or override");
        }
        if (request.decision() == DecisionType.CONFIRM) {
            String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
            if (note != null && note.length() > MAX_TEXT) {
                throw new InvalidDecisionException("note", "A note can be at most 1,000 characters");
            }
            return new DecisionRecord(app.id(), DecisionType.CONFIRM, app.recommendation(), app.recommendation(),
                    null, note, officerId, clock.instant());
        }
        Recommendation outcome = request.newOutcome();
        if (outcome == null || outcome == app.recommendation()) {
            throw new InvalidDecisionException("newOutcome", "Pick an outcome different from the recommendation");
        }
        String justification = request.justification() == null ? "" : request.justification().trim();
        if (justification.length() < MIN_JUSTIFICATION) {
            throw new InvalidDecisionException("justification", "A justification of at least 10 characters is required to override");
        }
        if (justification.length() > MAX_TEXT) {
            throw new InvalidDecisionException("justification", "A justification can be at most 1,000 characters");
        }
        return new DecisionRecord(app.id(), DecisionType.OVERRIDE, app.recommendation(), outcome,
                justification, null, officerId, clock.instant());
    }

    private LocalDate dateOf(LoanApplication a) {
        return a.submittedAt().atZone(clock.getZone()).toLocalDate();
    }
}
