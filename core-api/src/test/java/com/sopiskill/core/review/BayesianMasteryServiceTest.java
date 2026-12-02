package com.sopiskill.core.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

class BayesianMasteryServiceTest {

    private final Fsrs6Scheduler fsrs = new Fsrs6Scheduler();
    private final BayesianMasteryService service = new BayesianMasteryService(fsrs);

    @Test
    void effectiveCreditPenalizesHintsRevealedTutorAndRapidGuesses() {
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, false, false, 6000, "mcq", null))
                .isCloseTo(1.0, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, false, false, 6000, "short", "almost"))
                .isCloseTo(0.85, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 1, false, false, 6000, "mcq", null))
                .isCloseTo(0.60, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 2, false, false, 6000, "mcq", null))
                .isCloseTo(0.25, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, true, false, 6000, "mcq", null))
                .isCloseTo(0.0, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(false, 0, false, false, 6000, "mcq", null))
                .isCloseTo(0.0, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, false, true, 6000, "mcq", null))
                .isCloseTo(0.25, within(1e-9));
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, false, false, 800, "mcq", null))
                .isCloseTo(0.50, within(1e-9));
        // Speed rounds should not be penalized for <2s duration
        assertThat(BayesianMasteryService.computeEffectiveCredit(true, 0, false, false, 800, "speed", null))
                .isCloseTo(1.0, within(1e-9));

        // Phase 11F Soft-Evidence continuous credit + Jeffrey's sensor confidence weighting
        assertThat(BayesianMasteryService.computeSoftEffectiveCredit(true, 0, false, false, 6000, "short", "got_it", 0.84))
                .isCloseTo(0.84, within(1e-9));
        assertThat(BayesianMasteryService.computeSoftEffectiveCredit(true, 1, false, false, 6000, "short", "got_it", 0.80))
                .isCloseTo(0.48, within(1e-9));
        assertThat(BayesianMasteryService.computeSoftEffectiveCredit(true, 0, true, false, 6000, "short", "got_it", 0.90))
                .isCloseTo(0.0, within(1e-9));
        assertThat(BayesianMasteryService.computeSoftEffectiveCredit(true, 0, false, false, 700, "short", "got_it", 0.92))
                .isCloseTo(0.50, within(1e-9));
        assertThat(BayesianMasteryService.sensorAdjustedWeight(1.25, 0.90))
                .isCloseTo(1.25 * 0.95, within(1e-9));
        assertThat(BayesianMasteryService.sensorAdjustedWeight(1.25, 0.20))
                .isCloseTo(1.25 * 0.60, within(1e-9));
    }

    @Test
    void crossCourseTransferPriorAppliesOnlyAtOrAboveThreshold() {
        var transferred = BayesianMasteryService.initialPrior("beginner", 0.90, 0.90);
        assertThat(transferred.alpha()).isGreaterThan(3.0);
        assertThat(transferred.alpha() / (transferred.alpha() + transferred.beta())).isGreaterThan(0.70);

        var below = BayesianMasteryService.initialPrior("beginner", 0.75, 0.90);
        assertThat(below.alpha()).isCloseTo(1.0, within(1e-9));
        assertThat(below.beta()).isCloseTo(1.5, within(1e-9));
    }

    @Test
    void betaBinomialPosteriorAndRetrievabilityDecayClassifyOlmStates() {
        Instant t0 = Instant.parse("2026-01-01T00:00:00Z");
        var prior = BayesianMasteryService.initialPrior("beginner", null, null);

        var u1 = service.updateSkillMastery(
                prior.alpha(), prior.beta(), 0.0, 1.0, 5.0, null, 0,
                1.0, BayesianMasteryService.bloomWeight("apply"), 0, t0);
        var u2 = service.updateSkillMastery(
                u1.alpha(), u1.beta(), u1.effectiveEvidence(), u1.stability(), u1.difficulty(),
                t0, 1, 1.0, BayesianMasteryService.bloomWeight("apply"), 0, t0.plus(1, ChronoUnit.DAYS));
        var u3 = service.updateSkillMastery(
                u2.alpha(), u2.beta(), u2.effectiveEvidence(), u2.stability(), u2.difficulty(),
                t0.plus(1, ChronoUnit.DAYS), 2, 1.0, BayesianMasteryService.bloomWeight("apply"), 0,
                t0.plus(2, ChronoUnit.DAYS));

        assertThat(u3.proficiency()).isGreaterThan(0.75);
        assertThat(u3.effectiveEvidence()).isGreaterThanOrEqualTo(2.0);
        assertThat(u3.olmState()).isEqualTo("mastered");

        // After 90 days without review, retrievability decays below 0.85 -> rusty
        double r90 = service.computeLiveRetrievability(u3.stability(), t0.plus(2, ChronoUnit.DAYS), t0.plus(92, ChronoUnit.DAYS));
        assertThat(r90).isLessThan(0.85);
        assertThat(BayesianMasteryService.classifyOlmState(3, u3.proficiency(), r90, u3.effectiveEvidence(), 0))
                .isEqualTo("rusty");
        // Any unresolved mistake marks the concept struggling
        assertThat(BayesianMasteryService.classifyOlmState(3, u3.proficiency(), 0.95, u3.effectiveEvidence(), 1))
                .isEqualTo("struggling");
    }
}
