package com.sopiskill.core.review;

import org.springframework.stereotype.Component;

/**
 * Pure deterministic FSRS-6 DSR (Difficulty, Stability, Retrievability) scheduler.
 *
 * Implements the power-law forgetting curve:
 *   R(t, S) = (1 + factor * t / S)^(-w20), where factor = 0.9^(-1/w20) - 1
 * so that R(S, S) == 0.90 identically for any w20 > 0.
 */
@Component
public class Fsrs6Scheduler {

    public static final double DEFAULT_DESIRED_RETENTION = 0.90;
    public static final double DEFAULT_DECAY_W20 = 0.50;
    public static final String SCHEDULER_VERSION = "fsrs-6-dsr-v1";

    // Canonical FSRS 21-parameter vector (w0..w19 from OpenSpacedRepetition + w20 = 0.50 forgetting exponent).
    private static final double[] W = {
        0.40255, // w0: initial S for Again
        1.18385, // w1: initial S for Hard
        3.17300, // w2: initial S for Good
        15.69105, // w3: initial S for Easy
        7.19490, // w4: initial D anchor
        0.53450, // w5: initial D slope
        1.46040, // w6: D update step
        0.00460, // w7: D mean-reversion weight
        1.54575, // w8: recall S growth base
        0.11920, // w9: recall S saturation exponent
        1.01925, // w10: recall R sensitivity
        1.93950, // w11: forget S base
        0.11000, // w12: forget D exponent
        0.29605, // w13: forget S exponent
        2.26980, // w14: forget R sensitivity
        0.23150, // w15: Hard penalty
        2.98980, // w16: Easy bonus
        0.51655, // w17: same-day review exponent
        0.66210, // w18: same-day review offset
        0.06580, // w19: same-day stability damping
        DEFAULT_DECAY_W20 // w20: power-law forgetting exponent
    };

    public record CardState(
            int state,
            double stability,
            double difficulty,
            int reps,
            int lapses
    ) {}

    public record ReviewOutcome(
            int nextState,
            double nextStability,
            double nextDifficulty,
            int nextReps,
            int nextLapses,
            double retrievabilityAtReview,
            double elapsedDays,
            double scheduledDays,
            long intervalHours
    ) {}

    private final double desiredRetention;
    private final double decay;
    private final double factor;

    public Fsrs6Scheduler() {
        this(DEFAULT_DESIRED_RETENTION, W[20]);
    }

    public Fsrs6Scheduler(double desiredRetention, double decay) {
        this.desiredRetention = Math.max(0.70, Math.min(0.98, desiredRetention));
        this.decay = Math.max(0.10, Math.min(2.0, decay));
        this.factor = Math.pow(0.9, -1.0 / this.decay) - 1.0;
    }

    public double retrievability(double elapsedDays, double stability) {
        double safeDays = Math.max(0.0, elapsedDays);
        double safeStability = Math.max(0.1, stability);
        double r = Math.pow(1.0 + factor * (safeDays / safeStability), -decay);
        return Math.max(0.01, Math.min(1.0, r));
    }

    public double nextIntervalDays(double stability) {
        return nextIntervalDays(stability, desiredRetention);
    }

    public double nextIntervalDays(double stability, double targetRetention) {
        double safeStability = Math.max(0.1, stability);
        double rTarget = Math.max(0.70, Math.min(0.98, targetRetention));
        double days = (safeStability / factor) * (Math.pow(rTarget, -1.0 / decay) - 1.0);
        return Math.max(0.16, Math.min(365.0, days));
    }

    public ReviewOutcome initialState(int rating) {
        int r = clampRating(rating);
        double initS = switch (r) {
            case 1 -> W[0];
            case 2 -> W[1];
            case 4 -> Math.min(8.0, W[3]); // Cap initial lesson-1 card interval reasonably for learners
            default -> W[2];
        };
        double initD = clampDifficulty(W[4] - Math.exp(W[5] * (r - 1.0)) + 1.0);
        int nextState = (r == 1) ? 3 : 2;
        int nextLapses = (r == 1) ? 1 : 0;
        double scheduledDays = (r == 1) ? 0.25 : nextIntervalDays(initS);
        long intervalHours = (r == 1)
                ? 4L
                : Math.max(12L, Math.min(365L * 24L, Math.round(scheduledDays * 24.0)));
        return new ReviewOutcome(
                nextState,
                initS,
                initD,
                1,
                nextLapses,
                1.0,
                0.0,
                intervalHours / 24.0,
                intervalHours
        );
    }

    public ReviewOutcome review(CardState current, int rating, double elapsedDays) {
        int r = clampRating(rating);
        double safeElapsed = Math.max(0.0, elapsedDays);
        double s = Math.max(0.1, current.stability());
        double d = clampDifficulty(current.difficulty());

        if (current.reps() <= 0 && current.state() == 1) {
            return initialState(r);
        }

        double retrievability = retrievability(safeElapsed, s);
        double nextD = updateDifficulty(d, r);
        double nextS;
        int nextState;
        int nextLapses = current.lapses();

        if (safeElapsed < 1.0) {
            // Same-day short-term FSRS stability update
            double sameDayS = s * Math.exp(W[17] * (r - 3.0 + W[18])) * Math.pow(s, -W[19]);
            if (r == 1) {
                nextS = Math.max(0.25, Math.min(s * 0.6, sameDayS));
                nextState = 3;
                nextLapses++;
            } else {
                nextS = Math.max(0.4, Math.min(365.0, Math.max(s, sameDayS)));
                nextState = 2;
            }
        } else if (r == 1) {
            // Lapse / Forget stability
            double forgetS = W[11]
                    * Math.pow(d, -W[12])
                    * (Math.pow(s + 1.0, W[13]) - 1.0)
                    * Math.exp(W[14] * (1.0 - retrievability));
            nextS = Math.max(0.25, Math.min(s, forgetS));
            nextState = 3;
            nextLapses++;
        } else {
            // Successful recall stability (Hard=2, Good=3, Easy=4)
            double hardPenalty = (r == 2) ? W[15] : 1.0;
            double easyBonus = (r == 4) ? W[16] : 1.0;
            double growth = 1.0
                    + Math.exp(W[8])
                    * (11.0 - d)
                    * Math.pow(s, -W[9])
                    * (Math.exp(W[10] * (1.0 - retrievability)) - 1.0)
                    * hardPenalty
                    * easyBonus;
            nextS = Math.max(0.4, Math.min(365.0, s * Math.max(1.0, growth)));
            nextState = 2;
        }

        double rawDays = (r == 1) ? Math.min(1.0, Math.max(0.167, nextS * 0.5)) : nextIntervalDays(nextS);
        long intervalHours = (r == 1)
                ? Math.max(4L, Math.min(24L, Math.round(rawDays * 24.0)))
                : Math.max(12L, Math.min(365L * 24L, Math.round(rawDays * 24.0)));

        return new ReviewOutcome(
                nextState,
                nextS,
                nextD,
                current.reps() + 1,
                nextLapses,
                retrievability,
                safeElapsed,
                intervalHours / 24.0,
                intervalHours
        );
    }

    /**
     * Maps objective Active Recall quiz correctness & latency (`durationMs`) to FSRS rating 1..4.
     */
    public static int inferObjectiveRating(boolean correct, boolean hintUsed, Integer durationMs, String shortVerdict) {
        if (!correct) {
            return 1; // Again
        }
        if (hintUsed || "almost".equals(shortVerdict)) {
            return 2; // Hard
        }
        if (durationMs != null && durationMs > 25_000) {
            return 2; // Hard (slow recall)
        }
        if (durationMs != null && durationMs >= 1_500 && durationMs <= 8_000) {
            return 4; // Easy (fast, confident, non-guessing recall)
        }
        return 3; // Good
    }

    /**
     * Maps clean first-attempt lesson effective score (`0..1`) to initial review card rating.
     */
    public static int initialRatingFromEffectiveScore(double effectiveScore) {
        if (effectiveScore < 0.50) return 1;
        if (effectiveScore < 0.75) return 2;
        if (effectiveScore < 0.95) return 3;
        return 4;
    }

    private double updateDifficulty(double d, int rating) {
        double deltaD = -W[6] * (rating - 3.0);
        double linearDamped = d + deltaD * ((10.0 - d) / 9.0);
        double targetMean = clampDifficulty(W[4] - Math.exp(W[5] * 3.0) + 1.0); // D0(4)
        double next = W[7] * targetMean + (1.0 - W[7]) * linearDamped;
        return clampDifficulty(next);
    }

    private static int clampRating(int rating) {
        return Math.max(1, Math.min(4, rating));
    }

    private static double clampDifficulty(double d) {
        return Math.max(1.0, Math.min(10.0, d));
    }
}
