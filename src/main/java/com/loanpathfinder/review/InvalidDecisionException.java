package com.loanpathfinder.review;

/** Thrown when an override has a missing or short justification or the same outcome (FR-005). */
public class InvalidDecisionException extends RuntimeException {
    private final String field;

    public InvalidDecisionException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
