package com.loanpathfinder.scoring;

import java.math.BigDecimal;

/**
 * One change that would make the applicant Likely Qualified, holding everything else the same.
 * type is CREDIT_SCORE (target: score to reach), MONTHLY_DEBT (target: new monthly debt),
 * BOTH (target: score to reach, change: monthly debt cut), or LOAN (payment alone is too high).
 */
public record Suggestion(String type, BigDecimal change, BigDecimal target, String message) {
}
