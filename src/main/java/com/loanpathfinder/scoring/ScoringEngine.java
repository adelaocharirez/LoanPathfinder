package com.loanpathfinder.scoring;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Module: scoring. Pure calculation, no database or web code (NFR-003). */
@Component
public class ScoringEngine {

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWELVE = new BigDecimal("12");
    private static final String CREDIT_SCORE = "Credit score";
    private static final String DTI = "Debt-to-income ratio";
    private static final String MEETS_GUIDELINES = "Meets guidelines";

    /**
     * Calculates DTI, credit band, recommendation, both reason rows, and the principal reason.
     * Serves FR-002, FR-003, Domain Model: DTI, CreditScoreBand, ScoringRule, ExplanationReason.
     */
    public ScoreResult score(ScoringInput input, RuleSet ruleSet) {
        BigDecimal payment = monthlyPayment(input.loanAmount(), input.termMonths(), ruleSet.referenceAnnualRatePercent());
        BigDecimal monthlyIncome = input.annualIncome().divide(TWELVE, MC);
        BigDecimal dti = input.monthlyDebt().add(payment)
                .divide(monthlyIncome, MC)
                .multiply(HUNDRED)
                .setScale(1, RoundingMode.HALF_UP);

        int creditScore = input.creditScore();
        Recommendation recommendation = recommend(creditScore, dti, ruleSet);

        // Reason rows compare against the Likely Qualified guideline for each factor.
        BigDecimal dtiGuideline = creditScore >= ruleSet.strongMinScore()
                ? ruleSet.strongMaxDtiPercent()
                : ruleSet.likelyMaxDtiPercent();
        boolean scoreMet = creditScore >= ruleSet.likelyMinScore();
        boolean dtiMet = dti.compareTo(dtiGuideline) <= 0;

        ReasonRow scoreRow = new ReasonRow(CREDIT_SCORE, String.valueOf(creditScore),
                ruleSet.likelyMinScore() + " or higher", scoreMet, "credit-score-v" + ruleSet.version());
        ReasonRow dtiRow = new ReasonRow(DTI, dti.toPlainString() + "%",
                dtiGuideline.toPlainString() + "% or lower", dtiMet, "dti-v" + ruleSet.version());

        String principal;
        if (recommendation == Recommendation.LIKELY_QUALIFIED) {
            principal = MEETS_GUIDELINES;
        } else if (!scoreMet) {
            principal = CREDIT_SCORE;
        } else {
            principal = DTI;
        }

        return new ScoreResult(payment.setScale(2, RoundingMode.HALF_UP), dti, band(creditScore), recommendation,
                List.of(scoreRow, dtiRow), principal, ruleSet.version());
    }


    /**
     * What would it take: the smallest single change that would make this applicant Likely Qualified.
     * Returns an empty list if they already are. Each suggestion changes one thing and keeps the rest the same.
     */
    public List<Suggestion> whatIf(ScoringInput input, RuleSet ruleSet) {
        ScoreResult current = score(input, ruleSet);
        List<Suggestion> suggestions = new ArrayList<>();
        if (current.recommendation() == Recommendation.LIKELY_QUALIFIED) {
            return suggestions;
        }
        int creditScore = input.creditScore();
        BigDecimal dti = current.dtiPercent();

        // Option 1: raise the credit score, keeping debt the same.
        Integer targetScore = null;
        if (dti.compareTo(ruleSet.likelyMaxDtiPercent()) <= 0) {
            targetScore = ruleSet.likelyMinScore();
        } else if (dti.compareTo(ruleSet.strongMaxDtiPercent()) <= 0) {
            targetScore = ruleSet.strongMinScore();
        }
        if (targetScore != null && targetScore > creditScore) {
            int points = targetScore - creditScore;
            suggestions.add(new Suggestion("CREDIT_SCORE", BigDecimal.valueOf(points), BigDecimal.valueOf(targetScore),
                    "Raise your credit score to " + targetScore + " (+" + points + " points)"));
        }

        // Option 2: lower monthly debt, keeping the credit score the same.
        BigDecimal targetDti = null;
        if (creditScore >= ruleSet.strongMinScore()) {
            targetDti = ruleSet.strongMaxDtiPercent();
        } else if (creditScore >= ruleSet.likelyMinScore()) {
            targetDti = ruleSet.likelyMaxDtiPercent();
        }
        if (targetDti != null) {
            BigDecimal payment = monthlyPayment(input.loanAmount(), input.termMonths(), ruleSet.referenceAnnualRatePercent());
            BigDecimal maxTotal = input.annualIncome().divide(TWELVE, MC).multiply(targetDti).divide(HUNDRED, MC);
            BigDecimal cut = input.monthlyDebt().add(payment).subtract(maxTotal).setScale(0, RoundingMode.CEILING);
            if (cut.signum() > 0 && cut.compareTo(input.monthlyDebt()) <= 0) {
                BigDecimal newDebt = input.monthlyDebt().subtract(cut);
                suggestions.add(new Suggestion("MONTHLY_DEBT", cut, newDebt,
                        "Lower your monthly debt payments by about " + money(cut) + " (to " + money(newDebt) + ")"));
            }
        }

        // Option 3: if neither change works alone, both are needed (score to the Good band and DTI to its limit).
        if (suggestions.isEmpty()) {
            int points = Math.max(0, ruleSet.likelyMinScore() - creditScore);
            BigDecimal payment = monthlyPayment(input.loanAmount(), input.termMonths(), ruleSet.referenceAnnualRatePercent());
            BigDecimal maxTotal = input.annualIncome().divide(TWELVE, MC).multiply(ruleSet.likelyMaxDtiPercent()).divide(HUNDRED, MC);
            BigDecimal cut = input.monthlyDebt().add(payment).subtract(maxTotal).setScale(0, RoundingMode.CEILING);
            if (cut.compareTo(input.monthlyDebt()) <= 0) {
                suggestions.add(new Suggestion("BOTH", cut.max(BigDecimal.ZERO), BigDecimal.valueOf(ruleSet.likelyMinScore()),
                        "Raise your credit score to " + ruleSet.likelyMinScore() + " (+" + points
                                + " points) and lower your monthly debt payments by about " + money(cut.max(BigDecimal.ZERO))));
            } else {
                suggestions.add(new Suggestion("LOAN", null, null,
                        "The estimated loan payment alone is too high for your income. Try a smaller loan amount or a longer term."));
            }
        }
        return suggestions;
    }

    private static String money(BigDecimal amount) {
        NumberFormat f = NumberFormat.getCurrencyInstance(Locale.US);
        f.setMaximumFractionDigits(amount.stripTrailingZeros().scale() > 0 ? 2 : 0);
        return f.format(amount);
    }

    /** Standard amortization: P x r / (1 - (1 + r)^-n), with r = annual rate / 12. */
    private BigDecimal monthlyPayment(BigDecimal principal, int months, BigDecimal annualRatePercent) {
        BigDecimal r = annualRatePercent.divide(new BigDecimal("1200"), MC);
        BigDecimal growth = BigDecimal.ONE.add(r).pow(months, MC);
        BigDecimal denominator = BigDecimal.ONE.subtract(BigDecimal.ONE.divide(growth, MC));
        return principal.multiply(r).divide(denominator, MC);
    }

    /** Rules are checked in order and the first match wins (Domain Model: ScoringRule). */
    private Recommendation recommend(int creditScore, BigDecimal dti, RuleSet rules) {
        if (creditScore < rules.unlikelyBelowScore() || dti.compareTo(rules.unlikelyAboveDtiPercent()) > 0) {
            return Recommendation.UNLIKELY_QUALIFIED;
        }
        boolean likely = (creditScore >= rules.likelyMinScore() && dti.compareTo(rules.likelyMaxDtiPercent()) <= 0)
                || (creditScore >= rules.strongMinScore() && dti.compareTo(rules.strongMaxDtiPercent()) <= 0);
        return likely ? Recommendation.LIKELY_QUALIFIED : Recommendation.NEEDS_REVIEW;
    }

    private CreditBand band(int creditScore) {
        if (creditScore >= 740) {
            return CreditBand.EXCELLENT;
        }
        if (creditScore >= 670) {
            return CreditBand.GOOD;
        }
        if (creditScore >= 580) {
            return CreditBand.FAIR;
        }
        return CreditBand.POOR;
    }
}
