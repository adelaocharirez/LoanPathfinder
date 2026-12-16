package com.loanpathfinder.applicant.web;

import com.loanpathfinder.intake.ApplicationForm;
import com.loanpathfinder.intake.ApplicationNotFoundException;
import com.loanpathfinder.intake.ApplicationResult;
import com.loanpathfinder.intake.SubmissionResult;
import com.loanpathfinder.intake.IntakeService;
import com.loanpathfinder.intake.InvalidApplicationException;
import com.loanpathfinder.security.RateLimitExceededException;
import com.loanpathfinder.security.SessionOwnership;
import com.loanpathfinder.security.SubmissionRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Module: applicant.web. Applicant Application Form and Results pages. Every route returns 501 until the module behind it is implemented. */
@RestController
@RequestMapping("/api/applications")
public class ApplicantController {

    private final IntakeService intakeService;
    private final SessionOwnership sessionOwnership;
    private final SubmissionRateLimiter rateLimiter;

    public ApplicantController(IntakeService intakeService, SessionOwnership sessionOwnership, SubmissionRateLimiter rateLimiter) {
        this.intakeService = intakeService;
        this.sessionOwnership = sessionOwnership;
        this.rateLimiter = rateLimiter;
    }

    /** POST /api/applications -> SubmissionRateLimiter.checkAndRecord, IntakeService.submit, SessionOwnership.claim (FR-001) */
    @PostMapping
    public ResponseEntity<SubmissionResult> submit(@RequestBody ApplicationForm form, HttpSession session, HttpServletRequest request) {
        rateLimiter.checkAndRecord(request.getRemoteAddr());
        SubmissionResult result = intakeService.submit(form);
        sessionOwnership.claim(session.getId(), result.applicationId());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    /** GET /api/applications/{id}/result -> SessionOwnership.owns, IntakeService.getResult (FR-002) */
    @GetMapping("/{applicationId}/result")
    public ResponseEntity<ApplicationResult> result(@PathVariable String applicationId, HttpSession session) {
        requireOwner(session, applicationId);
        return ResponseEntity.ok(intakeService.getResult(applicationId));
    }

    /** GET /api/applications/{id}/reasons -> SessionOwnership.owns, IntakeService.getResult (FR-003) */
    @GetMapping("/{applicationId}/reasons")
    public ResponseEntity<Map<String, Object>> reasons(@PathVariable String applicationId, HttpSession session) {
        requireOwner(session, applicationId);
        ApplicationResult result = intakeService.getResult(applicationId);
        return ResponseEntity.ok(Map.of(
                "applicationId", result.applicationId(),
                "principalReason", result.principalReason(),
                "reasons", result.reasons()));
    }

    /** GET /api/applications/{id}/form -> SessionOwnership.owns, IntakeService.getSubmittedForm (FR-007) */
    @GetMapping("/{applicationId}/form")
    public ResponseEntity<ApplicationForm> submittedForm(@PathVariable String applicationId, HttpSession session) {
        requireOwner(session, applicationId);
        return ResponseEntity.ok(intakeService.getSubmittedForm(applicationId));
    }

    /** POST /api/applications/{id}/resubmit -> SubmissionRateLimiter.checkAndRecord, SessionOwnership.owns, IntakeService.resubmit, SessionOwnership.claim (FR-007) */
    @PostMapping("/{applicationId}/resubmit")
    public ResponseEntity<SubmissionResult> resubmit(@PathVariable String applicationId, @RequestBody ApplicationForm form, HttpSession session, HttpServletRequest request) {
        rateLimiter.checkAndRecord(request.getRemoteAddr());
        requireOwner(session, applicationId);
        SubmissionResult result = intakeService.resubmit(applicationId, form);
        sessionOwnership.claim(session.getId(), result.applicationId());
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    /** Another session's application is reported as not found, so IDs can't be probed (FR-011). */
    private void requireOwner(HttpSession session, String applicationId) {
        if (!sessionOwnership.owns(session.getId(), applicationId)) {
            throw new ApplicationNotFoundException(applicationId);
        }
    }

    @ExceptionHandler(ApplicationNotFoundException.class)
    public ResponseEntity<Map<String, String>> notFound(ApplicationNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("error", "not_found", "message", "Result not found"));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, String>> rateLimited(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("error", "rate_limited", "message", e.getMessage()));
    }

    @ExceptionHandler(InvalidApplicationException.class)
    public ResponseEntity<Map<String, Object>> invalid(InvalidApplicationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "error", "validation_failed",
                "message", "Some answers need to be fixed",
                "fieldErrors", e.getFieldErrors()));
    }

}
