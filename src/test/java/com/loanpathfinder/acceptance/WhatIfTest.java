package com.loanpathfinder.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loanpathfinder.scoring.Recommendation;
import com.loanpathfinder.scoring.RuleSet;
import com.loanpathfinder.scoring.ScoringEngine;
import com.loanpathfinder.scoring.ScoringInput;
import com.loanpathfinder.scoring.Suggestion;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What-if suggestions. Same inputs as ScoringRulesTest: income 120,000 (10,000 a month) and a 1,200 loan
 * over 12 months at 9.0%, so the payment is 104.94 and DTI = (debt + 104.94) / 10,000 x 100.
 */
class WhatIfTest {

    private final ScoringEngine engine = new ScoringEngine();

    private static final RuleSet V1 = new RuleSet(1, new BigDecimal("9.0"),
            580, new BigDecimal("43.0"), 670, new BigDecimal("36.0"), 740, new BigDecimal("43.0"));

    private ScoringInput input(int creditScore, String monthlyDebt) {
        return new ScoringInput(new BigDecimal("120000"), new BigDecimal(monthlyDebt), creditScore,
                new BigDecimal("1200"), 12);
    }

    private List<Suggestion> whatIf(int creditScore, String monthlyDebt) {
        return engine.whatIf(input(creditScore, monthlyDebt), V1);
    }

    @Test
    void test_whatIf_likelyQualifiedHasNoSuggestions() {
        assertTrue(whatIf(750, "2895.06").isEmpty());
    }

    @Test
    void test_whatIf_scoreOnly() {
        // 655 with DTI 41.0%: debt alone can't help (score is below 670), so only raise the score to 740.
        List<Suggestion> s = whatIf(655, "3995.06");
        assertEquals(1, s.size());
        assertEquals("CREDIT_SCORE", s.get(0).type());
        assertEquals(0, new BigDecimal("740").compareTo(s.get(0).target()));
        assertEquals(0, new BigDecimal("85").compareTo(s.get(0).change()));
    }

    @Test
    void test_whatIf_scoreOrDebt() {
        // 700 with DTI 41.0%: either raise the score to 740, or get DTI to 36.0% by cutting about $501.
        List<Suggestion> s = whatIf(700, "3995.06");
        assertEquals(2, s.size());
        assertEquals("CREDIT_SCORE", s.get(0).type());
        assertEquals(0, new BigDecimal("740").compareTo(s.get(0).target()));
        assertEquals("MONTHLY_DEBT", s.get(1).type());
        assertEquals(0, new BigDecimal("501").compareTo(s.get(1).change()));
    }

    @Test
    void test_whatIf_debtOnlyWhenDtiTooHigh() {
        // 700 with DTI 50.0%: no score fixes DTI above 43%, so only cut debt by about $1,401.
        List<Suggestion> s = whatIf(700, "4895.06");
        assertEquals(1, s.size());
        assertEquals("MONTHLY_DEBT", s.get(0).type());
        assertEquals(0, new BigDecimal("1401").compareTo(s.get(0).change()));
    }

    @Test
    void test_whatIf_bothWhenNeitherAloneWorks() {
        // 600 with debt 5,000: needs score 670 (+70) and a debt cut of about $1,505.
        List<Suggestion> s = whatIf(600, "5000");
        assertEquals(1, s.size());
        assertEquals("BOTH", s.get(0).type());
        assertEquals(0, new BigDecimal("1505").compareTo(s.get(0).change()));
    }

    @Test
    void test_whatIf_followingASuggestionQualifies() {
        for (Suggestion g : whatIf(700, "3995.06")) {
            ScoringInput changed = g.type().equals("CREDIT_SCORE")
                    ? input(g.target().intValue(), "3995.06")
                    : input(700, g.target().toPlainString());
            assertEquals(Recommendation.LIKELY_QUALIFIED, engine.score(changed, V1).recommendation(), g.message());
        }
    }
}
