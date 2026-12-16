package com.loanpathfinder.intake;

import com.loanpathfinder.audit.AuditEvent;
import com.loanpathfinder.audit.AuditLog;
import com.loanpathfinder.persistence.ApplicationRepository;
import com.loanpathfinder.persistence.ApplicationStatus;
import com.loanpathfinder.persistence.LoanApplication;
import com.loanpathfinder.rules.RuleSetService;
import com.loanpathfinder.scoring.RuleSet;
import com.loanpathfinder.scoring.ScoreResult;
import com.loanpathfinder.scoring.ScoringEngine;
import com.loanpathfinder.scoring.ScoringInput;
import com.loanpathfinder.scoring.Suggestion;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.security.SecureRandom;
import java.time.Clock;
import org.springframework.stereotype.Service;

/** Module: intake. Checks a submission, scores it, and saves it (FR-001, FR-002, FR-007). */
@Service
public class IntakeService {

    public static final String DISCLAIMER = "This is a pre-qualification, not a loan offer or final decision.";
    private static final String ID_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final Set<Integer> TERMS = Set.of(12, 24, 36, 48, 60, 72);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final ScoringEngine scoringEngine;
    private final RuleSetService ruleSetService;
    private final AuditLog auditLog;
    private final ApplicationRepository applications;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public IntakeService(ScoringEngine scoringEngine, RuleSetService ruleSetService, AuditLog auditLog,
                         ApplicationRepository applications, Clock clock) {
        this.scoringEngine = scoringEngine;
        this.ruleSetService = ruleSetService;
        this.auditLog = auditLog;
        this.applications = applications;
        this.clock = clock;
    }

    /** Validates, scores with the active rule set, saves as PENDING, and writes a "scored" audit entry in one transaction. */
    public synchronized SubmissionResult submit(ApplicationForm form) {
        validate(form);
        RuleSet ruleSet = ruleSetService.getActive();
        ScoreResult score = scoringEngine.score(new ScoringInput(form.annualIncome(), form.monthlyDebt(),
                form.creditScore(), form.loanAmount(), form.termMonths()), ruleSet);

        LoanApplication application = new LoanApplication(newApplicationId(), clock.instant(),
                form.annualIncome(), form.monthlyDebt(), form.creditScore(), form.loanAmount(), form.termMonths(),
                form.email(), score.dtiPercent(), score.creditBand(), score.recommendation(), score.reasons(),
                score.principalReason(), score.ruleSetVersion(), ApplicationStatus.PENDING, 0L);
        applications.save(application);
        auditLog.append(new AuditEvent("system", application.id(), "scored", score.ruleSetVersion(),
                null, score.recommendation().name(), null));
        return new SubmissionResult(application.id(), application.recommendation(), null);
    }

    /** Same as submit, and marks previousApplicationId SUPERSEDED if it is still PENDING (FR-007). */
    public synchronized SubmissionResult resubmit(String previousApplicationId, ApplicationForm form) {
        LoanApplication previous = applications.findById(previousApplicationId)
                .orElseThrow(() -> new ApplicationNotFoundException(previousApplicationId));
        SubmissionResult created = submit(form);
        if (previous.status() != ApplicationStatus.PENDING) {
            return created;
        }
        applications.save(withStatus(previous, ApplicationStatus.SUPERSEDED));
        auditLog.append(new AuditEvent("system", previous.id(), "superseded", previous.ruleSetVersion(),
                ApplicationStatus.PENDING.name(), ApplicationStatus.SUPERSEDED.name(), "replaced by " + created.applicationId()));
        return new SubmissionResult(created.applicationId(), created.recommendation(), previous.id());
    }

    /** Recommendation, reasons, application ID, and disclaimer for the Results page (FR-002, FR-003). */
    public ApplicationResult getResult(String applicationId) {
        LoanApplication a = applications.findById(applicationId)
                .orElseThrow(() -> new ApplicationNotFoundException(applicationId));
        List<Suggestion> suggestions = List.of();
        if (a.annualIncome() != null) {
            RuleSet ruleSet = ruleSetService.getActive();
            if (ruleSet.version() == a.ruleSetVersion()) {
                suggestions = scoringEngine.whatIf(new ScoringInput(a.annualIncome(), a.monthlyDebt(),
                        a.creditScore(), a.loanAmount(), a.termMonths()), ruleSet);
            }
        }
        return new ApplicationResult(a.id(), a.recommendation(), a.dtiPercent(), a.creditBand(), a.reasons(),
                a.principalReason(), DISCLAIMER, a.ruleSetVersion(), suggestions);
    }

    /** The values the applicant submitted, used to pre-fill the form (FR-007). */
    public ApplicationForm getSubmittedForm(String applicationId) {
        LoanApplication a = applications.findById(applicationId)
                .filter(app -> app.annualIncome() != null)
                .orElseThrow(() -> new ApplicationNotFoundException(applicationId));
        return new ApplicationForm(a.annualIncome(), a.monthlyDebt(), a.creditScore(), a.loanAmount(),
                a.termMonths(), true, a.email());
    }

    private static LoanApplication withStatus(LoanApplication a, ApplicationStatus status) {
        return new LoanApplication(a.id(), a.submittedAt(), a.annualIncome(), a.monthlyDebt(), a.creditScore(),
                a.loanAmount(), a.termMonths(), a.email(), a.dtiPercent(), a.creditBand(), a.recommendation(),
                a.reasons(), a.principalReason(), a.ruleSetVersion(), status, a.version() + 1);
    }

    /** Server-side checks for every field (Domain Model: FinancialProfile and loan request fields). */
    private void validate(ApplicationForm form) {
        Map<String, String> errors = new LinkedHashMap<>();
        checkMoney(errors, "annualIncome", "Annual income", form.annualIncome(), false, "999999999");
        checkMoney(errors, "monthlyDebt", "Monthly debt", form.monthlyDebt(), true, "9999999");
        if (form.creditScore() == null) {
            errors.put("creditScore", "Credit score is required");
        } else if (form.creditScore() < 300 || form.creditScore() > 850) {
            errors.put("creditScore", "Credit score must be between 300 and 850");
        }
        checkMoney(errors, "loanAmount", "Loan amount", form.loanAmount(), false, "9999999");
        if (form.termMonths() == null) {
            errors.put("termMonths", "Loan term is required");
        } else if (!TERMS.contains(form.termMonths())) {
            errors.put("termMonths", "Loan term must be 12, 24, 36, 48, 60, or 72 months");
        }
        if (!Boolean.TRUE.equals(form.acknowledged())) {
            errors.put("acknowledged", "You must confirm this is a pre-qualification, not a loan offer");
        }
        String email = form.email();
        if (email != null && !email.isEmpty() && (email.length() > 254 || !EMAIL.matcher(email).matches())) {
            errors.put("email", "Enter a valid email address of 254 characters or less");
        }
        if (!errors.isEmpty()) {
            throw new InvalidApplicationException(errors);
        }
    }

    /** Required amount, more than 0 (or 0 or more when zeroAllowed), at most max, up to 2 decimal places. */
    private static void checkMoney(Map<String, String> errors, String field, String label, BigDecimal value,
                                   boolean zeroAllowed, String max) {
        if (value == null) {
            errors.put(field, label + " is required");
            return;
        }
        boolean tooLow = zeroAllowed ? value.signum() < 0 : value.signum() <= 0;
        if (tooLow || value.compareTo(new BigDecimal(max)) > 0) {
            String min = zeroAllowed ? "0 or more" : "more than 0";
            errors.put(field, label + " must be " + min + " and at most " + String.format("%,d", Long.parseLong(max)));
        } else if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " can have at most 2 decimal places");
        }
    }

    /** "A-" plus 10 random characters, so IDs can't be guessed (Domain Model: LoanApplication). */
    private String newApplicationId() {
        StringBuilder id = new StringBuilder("A-");
        for (int i = 0; i < 10; i++) {
            id.append(ID_CHARS.charAt(random.nextInt(ID_CHARS.length())));
        }
        return id.toString();
    }
}
