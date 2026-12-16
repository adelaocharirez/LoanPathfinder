package com.loanpathfinder.review.web;

import com.loanpathfinder.persistence.ApplicationStatus;
import com.loanpathfinder.persistence.DecisionRecord;
import com.loanpathfinder.review.CaseAlreadyDecidedException;
import com.loanpathfinder.review.CaseNotFoundException;
import com.loanpathfinder.review.InvalidDecisionException;
import com.loanpathfinder.scoring.Recommendation;
import java.time.LocalDate;
import com.loanpathfinder.review.CaseView;
import com.loanpathfinder.review.DecisionRequest;
import com.loanpathfinder.review.QueuePage;
import com.loanpathfinder.review.QueueQuery;
import com.loanpathfinder.review.ReviewService;
import com.loanpathfinder.security.AccessControl;
import com.loanpathfinder.security.AccessDeniedException;
import com.loanpathfinder.security.Role;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Module: review.web. Loan officer Review Queue and Case Review pages. Every route returns 501 until the module behind it is implemented. */
@RestController
@RequestMapping("/api/review")
public class ReviewController {

    private final ReviewService reviewService;
    private final AccessControl accessControl;

    public ReviewController(ReviewService reviewService, AccessControl accessControl) {
        this.reviewService = reviewService;
        this.accessControl = accessControl;
    }

    /** GET /api/review/queue -> AccessControl.currentUser, AccessControl.requireRole(LOAN_OFFICER), ReviewService.listQueue (FR-004) */
    @GetMapping("/queue")
    public ResponseEntity<QueuePage> queue(@RequestHeader(value = "X-Staff-Id", required = false) String staffId, @RequestHeader(value = "X-Staff-Role", required = false) String staffRole, @RequestParam(required = false) String status, @RequestParam(required = false) String recommendation, @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String search, @RequestParam(required = false) String sort, @RequestParam(defaultValue = "1") int page) {
        accessControl.requireRole(accessControl.currentUser(staffId, staffRole), Role.LOAN_OFFICER);
        ApplicationStatus statusFilter = status == null ? null : ApplicationStatus.valueOf(status);
        Recommendation recFilter = recommendation == null || recommendation.isBlank() ? null : Recommendation.valueOf(recommendation);
        LocalDate fromDate = from == null || from.isBlank() ? null : LocalDate.parse(from);
        LocalDate toDate = to == null || to.isBlank() ? null : LocalDate.parse(to);
        String searchText = search == null || search.isBlank() ? null : search;
        return ResponseEntity.ok(reviewService.listQueue(new QueueQuery(statusFilter, recFilter, fromDate, toDate, searchText, sort, page)));
    }

    /** GET /api/review/cases/{id} -> AccessControl.currentUser, AccessControl.requireRole(LOAN_OFFICER), ReviewService.getCase (FR-005) */
    @GetMapping("/cases/{applicationId}")
    public ResponseEntity<CaseView> caseView(@PathVariable String applicationId, @RequestHeader(value = "X-Staff-Id", required = false) String staffId, @RequestHeader(value = "X-Staff-Role", required = false) String staffRole) {
        accessControl.requireRole(accessControl.currentUser(staffId, staffRole), Role.LOAN_OFFICER);
        return ResponseEntity.ok(reviewService.getCase(applicationId));
    }

    /** POST /api/review/cases/{id}/decision -> AccessControl.currentUser, AccessControl.requireRole(LOAN_OFFICER), ReviewService.recordDecision (FR-005) */
    @PostMapping("/cases/{applicationId}/decision")
    public ResponseEntity<DecisionRecord> decide(@PathVariable String applicationId, @RequestBody DecisionRequest request, @RequestHeader(value = "X-Staff-Id", required = false) String staffId, @RequestHeader(value = "X-Staff-Role", required = false) String staffRole) {
        var officer = accessControl.currentUser(staffId, staffRole);
        accessControl.requireRole(officer, Role.LOAN_OFFICER);
        return ResponseEntity.ok(reviewService.recordDecision(applicationId, request, officer.userId()));
    }

    @ExceptionHandler(InvalidDecisionException.class)
    public ResponseEntity<Map<String, Object>> invalidDecision(InvalidDecisionException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "error", "validation_failed",
                "message", e.getMessage(),
                "fieldErrors", Map.of(e.getField(), e.getMessage())));
    }

    @ExceptionHandler(CaseAlreadyDecidedException.class)
    public ResponseEntity<Map<String, String>> alreadyDecided(CaseAlreadyDecidedException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("error", "already_decided", "message", "This case was already decided"));
    }

    @ExceptionHandler(CaseNotFoundException.class)
    public ResponseEntity<Map<String, String>> caseNotFound(CaseNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not_found", "message", "Case not found"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> accessDenied(AccessDeniedException e) {
        return e.isAuthenticated()
                ? ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "forbidden", "message", e.getMessage()))
                : ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "unauthenticated", "message", e.getMessage()));
    }

}
