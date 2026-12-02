package com.sopiskill.core.review;

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * Neuro-Symbolic Beta-Binomial Proficiency + FSRS-6 Retrievability Mastery Engine.
 *
 * Combines:
 *   - Clean telemetry (`y_eff` from first-attempt performance, hint/solution penalties, rapid-guess filter)
 *   - Bloom cognitive weighting (`remember=0.80, understand=1.00, apply=1.25, analyze=1.50`)
 *   - Beta-Binomial posterior with recency decay `gamma = 0.92`: P_k = alpha / (alpha + beta)
 *   - FSRS-6 power-law memory retrievability R_k(t, S_k) -> EffectiveMastery = P_k * R_k
 */
@Service
public class BayesianMasteryService {

    public static final double RECENCY_GAMMA = 0.92;
    public static final double PASS_THRESHOLD = 0.70;
    public static final double MASTERED_PROFICIENCY = 0.75;
    public static final double MASTERED_RETRIEVABILITY = 0.85;
    public static final double MASTERED_MIN_EVIDENCE = 2.0;
    public static final int RAPID_GUESS_THRESHOLD_MS = 2_000;

    public record Prior(double alpha, double beta) {}

    public record MasteryUpdate(
            double alpha,
            double beta,
            double effectiveEvidence,
            double proficiency,
            double confidence,
            double stability,
            double difficulty,
            double retrievability,
            double effectiveMastery,
            String olmState
    ) {}

    private final Fsrs6Scheduler fsrs;

    public BayesianMasteryService(Fsrs6Scheduler fsrs) {
        this.fsrs = fsrs;
    }

    /**
     * Computes clean first-attempt effective credit `y_eff in [0.0, 1.0]`.
     */
    public static double computeEffectiveCredit(
            boolean finalCorrect,
            int priorFailures,
            boolean solutionRevealed,
            boolean tutorConsulted,
            Integer durationMs,
            String blockType,
            String shortVerdict
    ) {
        if (!finalCorrect || solutionRevealed) {
            return 0.0;
        }
        double raw;
        if (priorFailures <= 0) {
            raw = ("short".equals(blockType) && "almost".equals(shortVerdict)) ? 0.85 : 1.0;
        } else if (priorFailures == 1) {
            raw = 0.60;
        } else {
            raw = 0.25;
        }
        if (tutorConsulted && raw > 0.25) {
            raw = 0.25;
        }
        // Rapid-guess penalty on cognitive question formats (exclude speed round which is intentionally rapid)
        if (!"speed".equals(blockType) && durationMs != null && durationMs > 0 && durationMs < RAPID_GUESS_THRESHOLD_MS) {
            return Math.min(raw, 0.50);
        }
        return raw;
    }

    /**
     * Phase 11F Soft-Evidence Beta-Binomial credit:
     * Combines anti-gaming penalties (priorFailures, solutionRevealed, tutorConsulted, rapid guess)
     * with continuous RLCD-calibrated System-1 probability `y_sensor in [0.0, 1.0]`.
     */
    public static double computeSoftEffectiveCredit(
            boolean finalCorrect,
            int priorFailures,
            boolean solutionRevealed,
            boolean tutorConsulted,
            Integer durationMs,
            String blockType,
            String shortVerdict,
            Double calibratedSensorScore
    ) {
        if (calibratedSensorScore == null) {
            return computeEffectiveCredit(
                    finalCorrect, priorFailures, solutionRevealed, tutorConsulted, durationMs, blockType, shortVerdict
            );
        }
        if (!finalCorrect || solutionRevealed) {
            return 0.0;
        }
        double eta;
        if (priorFailures <= 0) {
            eta = 1.0;
        } else if (priorFailures == 1) {
            eta = 0.60;
        } else {
            eta = 0.25;
        }
        if (tutorConsulted && eta > 0.25) {
            eta = 0.25;
        }
        double clampedSensor = Math.max(0.0, Math.min(1.0, calibratedSensorScore));
        double yEff = eta * clampedSensor;
        if (!"speed".equals(blockType) && durationMs != null && durationMs > 0 && durationMs < RAPID_GUESS_THRESHOLD_MS) {
            return Math.min(yEff, 0.50);
        }
        return yEff;
    }

    /**
     * Jeffrey's-rule inspired weight modulation by System-1 sensor confidence `c_jev in [0, 1]`.
     */
    public static double sensorAdjustedWeight(double bloomWeight, Double sensorConfidence) {
        if (sensorConfidence == null) {
            return bloomWeight;
        }
        double c = Math.max(0.0, Math.min(1.0, sensorConfidence));
        return bloomWeight * (0.50 + 0.50 * c);
    }

    public static double bloomWeight(String cognitiveLevel) {
        if (cognitiveLevel == null) return 1.0;
        return switch (cognitiveLevel.trim().toLowerCase()) {
            case "remember" -> 0.80;
            case "understand" -> 1.00;
            case "apply" -> 1.25;
            case "analyze", "evaluate", "create" -> 1.50;
            default -> 1.00;
        };
    }

    public static Prior initialPrior(String learnerLevel, Double transferSimilarity, Double transferredProficiency) {
        if (transferSimilarity != null && transferSimilarity >= 0.82 && transferredProficiency != null) {
            double clampedP = Math.max(0.05, Math.min(0.95, transferredProficiency));
            double sim = Math.min(1.0, transferSimilarity);
            return new Prior(1.0 + 3.0 * sim * clampedP, 1.0 + 3.0 * sim * (1.0 - clampedP));
        }
        String lvl = learnerLevel == null ? "beginner" : learnerLevel.trim().toLowerCase();
        return switch (lvl) {
            case "advanced" -> new Prior(2.0, 1.0);
            case "intermediate" -> new Prior(1.5, 1.5);
            default -> new Prior(1.0, 1.5);
        };
    }

    public MasteryUpdate updateSkillMastery(
            double currentAlpha,
            double currentBeta,
            double currentEvidence,
            double currentStability,
            double currentDifficulty,
            Instant lastReviewAt,
            int previousAttempts,
            double effectiveCredit,
            double weight,
            int openMistakesCount,
            Instant now
    ) {
        double safeWeight = Math.max(0.25, Math.min(2.0, weight));
        double safeCredit = Math.max(0.0, Math.min(1.0, effectiveCredit));

        double nextAlpha = Math.max(0.5, RECENCY_GAMMA * currentAlpha) + safeWeight * safeCredit;
        double nextBeta = Math.max(0.5, RECENCY_GAMMA * currentBeta) + safeWeight * (1.0 - safeCredit);
        double nextEvidence = currentEvidence + safeWeight;

        double proficiency = nextAlpha / (nextAlpha + nextBeta);
        double confidence = 1.0 - (1.0 / (1.0 + nextEvidence));

        int inferredRating = Fsrs6Scheduler.initialRatingFromEffectiveScore(safeCredit);
        double elapsedDays = lastReviewAt == null
                ? 0.0
                : Math.max(0.0, Duration.between(lastReviewAt, now).toSeconds() / 86400.0);

        Fsrs6Scheduler.ReviewOutcome memoryOutcome = previousAttempts <= 0
                ? fsrs.initialState(inferredRating)
                : fsrs.review(
                        new Fsrs6Scheduler.CardState(
                                inferredRating == 1 ? 3 : 2,
                                Math.max(0.25, currentStability),
                                currentDifficulty,
                                Math.max(1, previousAttempts),
                                0
                        ),
                        inferredRating,
                        elapsedDays
                );

        double retrievability = 1.0; // Just observed now at t=0
        double effectiveMastery = proficiency * retrievability;
        String olmState = classifyOlmState(
                previousAttempts + 1,
                proficiency,
                retrievability,
                nextEvidence,
                openMistakesCount
        );

        return new MasteryUpdate(
                nextAlpha,
                nextBeta,
                nextEvidence,
                proficiency,
                confidence,
                memoryOutcome.nextStability(),
                memoryOutcome.nextDifficulty(),
                retrievability,
                effectiveMastery,
                olmState
        );
    }

    public double computeLiveRetrievability(double stability, Instant lastReviewAt, Instant now) {
        if (lastReviewAt == null) return 1.0;
        double elapsedDays = Math.max(0.0, Duration.between(lastReviewAt, now).toSeconds() / 86400.0);
        return fsrs.retrievability(elapsedDays, stability);
    }

    public static String classifyOlmState(
            int attempts,
            double proficiency,
            double retrievability,
            double effectiveEvidence,
            int openMistakesCount
    ) {
        if (attempts <= 0) {
            return "unseen";
        }
        if (proficiency < PASS_THRESHOLD || openMistakesCount > 0) {
            return "struggling";
        }
        if (retrievability < MASTERED_RETRIEVABILITY) {
            return "rusty";
        }
        if (proficiency >= MASTERED_PROFICIENCY && effectiveEvidence >= MASTERED_MIN_EVIDENCE) {
            return "mastered";
        }
        return "rusty";
    }
}
